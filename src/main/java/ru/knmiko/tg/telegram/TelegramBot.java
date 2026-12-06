package ru.knmiko.tg.telegram;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.auth.AuthManager;
import ru.knmiko.tg.util.Log;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Потокобезопасный клиент Telegram Bot API на встроенном java.net.http.HttpClient.
 * Никогда не логирует токен бота или полный URL с токеном.
 */
public class TelegramBot {

    private final String token;
    private final String botUsername;
    private final String apiBaseUrl;
    private final Gson gson = new GsonBuilder().create();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .build();
    private final AtomicLong offset = new AtomicLong(0);
    private volatile boolean running = false;
    private Thread thread;

    public TelegramBot(String token, String botUsername) {
        this(token, botUsername, "https://api.telegram.org/bot");
    }

    public TelegramBot(String token, String botUsername, String apiBaseUrl) {
        this.token = token;
        this.botUsername = botUsername;
        this.apiBaseUrl = apiBaseUrl;
    }

    public static boolean isValidTokenFormat(String token) {
        if (token == null) return false;
        String t = token.trim();
        return !t.isEmpty() && !t.contains("ВАШ_ТОКЕН") && t.matches("^\\d{6,15}:[A-Za-z0-9_-]{20,}$");
    }

    public void start() {
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "KnMikoTG-Telegram");
        thread.setDaemon(true);
        thread.start();
    }

    public void stop() {
        running = false;
        if (thread != null) thread.interrupt();
    }

    private String api(String method) {
        return apiBaseUrl + token + "/" + method;
    }

    private void loop() {
        Log.info("§aTelegram long-polling запущен.");
        while (running) {
            try {
                JsonObject body = new JsonObject();
                body.addProperty("offset", offset.get());
                body.addProperty("timeout", 25);
                JsonArray allowed = new JsonArray();
                allowed.add("message");
                allowed.add("callback_query");
                body.add("allowed_updates", allowed);

                JsonObject resp = post("getUpdates", body);
                if (resp != null && resp.has("ok") && resp.get("ok").getAsBoolean()) {
                    JsonArray arr = resp.getAsJsonArray("result");
                    if (arr != null) {
                        for (JsonElement el : arr) {
                            JsonObject upd = el.getAsJsonObject();
                            long id = upd.get("update_id").getAsLong();
                            offset.set(Math.max(offset.get(), id + 1));
                            handleUpdate(upd);
                        }
                    }
                }
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                if (running) {
                    Log.warn("§eОшибка Telegram polling: %s", e.getClass().getSimpleName());
                    try { Thread.sleep(3000); } catch (InterruptedException ie) { break; }
                }
            }
        }
    }

    private void handleUpdate(JsonObject upd) {
        try {
            if (upd.has("message")) {
                handleMessage(upd.getAsJsonObject("message"));
            } else if (upd.has("callback_query")) {
                handleCallback(upd.getAsJsonObject("callback_query"));
            }
        } catch (Exception e) {
            Log.warn("§eОшибка обработки update: %s", e.getClass().getSimpleName());
        }
    }

    private void handleMessage(JsonObject msg) {
        if (!msg.has("chat") || !msg.has("text") || !msg.has("from")) return;

        JsonObject from = msg.getAsJsonObject("from");
        if (from.has("is_bot") && from.get("is_bot").getAsBoolean()) return;
        if (!from.has("id")) return;
        long tgUserId = from.get("id").getAsLong();

        JsonObject chat = msg.getAsJsonObject("chat");
        String chatType = chat.has("type") ? chat.get("type").getAsString() : "";
        if (!"private".equals(chatType)) {
            return; // Принимаем команды и коды только в личной переписке
        }

        long chatId = chat.get("id").getAsLong();
        String text = msg.get("text").getAsString().trim();
        if (text.length() > 128) return;

        AuthManager auth = KnMikoTGMod.getAuthManager();
        if (auth == null) return;

        if (text.equalsIgnoreCase("/start") || text.equalsIgnoreCase("/help")) {
            sendMessage(chatId,
                    "Привет! Я бот авторизации сервера Minecraft.\n\n" +
                    "Как привязать аккаунт:\n" +
                    "1. Зайдите на сервер и введите /tg\n" +
                    "2. Отправьте мне полученный цифровой код сюда.\n\n" +
                    "Команды: /status — статус привязки.");
            return;
        }

        if (text.equalsIgnoreCase("/status")) {
            UUID bound = auth.getUuidByTgUser(tgUserId);
            if (bound == null) {
                sendMessage(chatId, "Ваш Telegram ещё не привязан ни к одному аккаунту.");
            } else {
                String name = auth.getPlayerName(bound);
                sendMessage(chatId, "Привязан к игроку: " + name + "\nСостояние: " + auth.getState(bound));
            }
            return;
        }

        if (text.equalsIgnoreCase("/unlink")) {
            UUID bound = auth.getUuidByTgUser(tgUserId);
            if (bound == null) {
                sendMessage(chatId, "Ваш Telegram не привязан ни к одному аккаунту.");
            } else {
                sendUnlinkConfirm(chatId, bound, auth.getPlayerName(bound));
            }
            return;
        }

        // Проверяем формат кода (только цифры, длина 8..16)
        if (text.matches("^\\d{8,16}$")) {
            if (auth.isRateLimited(tgUserId)) {
                sendMessage(chatId, "Слишком много неверных попыток. Попробуйте позже (через 10 минут).");
                return;
            }
            boolean ok = auth.tryBind(tgUserId, chatId, text);
            if (ok) {
                sendMessage(chatId, "Аккаунт успешно привязан! Вы авторизованы на сервере.");
            } else {
                sendMessage(chatId, "Код неверный или устарел. Введите /tg в игре, чтобы получить новый.");
            }
        }
    }

    private void handleCallback(JsonObject cb) {
        String cbId = cb.has("id") ? cb.get("id").getAsString() : "";
        String data = cb.has("data") ? cb.get("data").getAsString() : "";
        if (!cb.has("from") || !cb.has("message")) {
            answerCallback(cbId, "Некорректный запрос");
            return;
        }

        JsonObject from = cb.getAsJsonObject("from");
        if (!from.has("id") || (from.has("is_bot") && from.get("is_bot").getAsBoolean())) {
            answerCallback(cbId, "Нет доступа");
            return;
        }
        long telegramUserId = from.get("id").getAsLong();

        JsonObject msg = cb.getAsJsonObject("message");
        long chatId = msg.getAsJsonObject("chat").get("id").getAsLong();
        int msgId = msg.get("message_id").getAsInt();

        AuthManager auth = KnMikoTGMod.getAuthManager();
        if (auth == null) return;

        if (!data.startsWith("approve:") && !data.startsWith("deny:")
                && !data.startsWith("unlink_confirm:") && !data.startsWith("unlink_cancel:")) {
            answerCallback(cbId, "Неизвестное действие");
            return;
        }

        UUID uuid;
        try {
            uuid = UUID.fromString(data.substring(data.indexOf(':') + 1));
        } catch (IllegalArgumentException e) {
            answerCallback(cbId, "Некорректные данные");
            return;
        }

        Long ownerTelegramId = auth.getOwnerTgUserId(uuid);
        Long ownerChatId = auth.getOwnerChatId(uuid);

        if (ownerTelegramId == null || telegramUserId != ownerTelegramId) {
            answerCallback(cbId, "Нет доступа");
            return;
        }

        if (ownerChatId == null || chatId != ownerChatId) {
            answerCallback(cbId, "Неверный чат");
            return;
        }

        if (data.startsWith("unlink_confirm:")) {
            auth.resetAccount(uuid);
            answerCallback(cbId, "Аккаунт отвязан");
            editMessage(chatId, msgId, "Привязка аккаунта успешно удалена.");
            return;
        }
        if (data.startsWith("unlink_cancel:")) {
            answerCallback(cbId, "Отменено");
            editMessage(chatId, msgId, "Отвязка аккаунта отменена.");
            return;
        }

        if (!auth.isPendingLogin(uuid, msgId)) {
            answerCallback(cbId, "Запрос недействителен");
            return;
        }

        if (data.startsWith("approve:")) {
            if (auth.approveLogin(uuid, msgId)) {
                answerCallback(cbId, "Вход подтверждён");
                editMessage(chatId, msgId, "Вход подтверждён для игрока " + auth.getPlayerName(uuid) + ".");
            } else {
                answerCallback(cbId, "Запрос уже обработан");
            }
        } else {
            if (auth.denyLogin(uuid, msgId)) {
                answerCallback(cbId, "Вход отклонён");
                editMessage(chatId, msgId, "Вход отклонён для игрока " + auth.getPlayerName(uuid) + ".");
            } else {
                answerCallback(cbId, "Запрос уже обработан");
            }
        }
    }

    private JsonObject post(String method, JsonObject body) throws Exception {
        String json = gson.toJson(body);
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create(api(method)))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() != 200) {
            Log.warn("Telegram API (%s) вернул HTTP %d", method, resp.statusCode());
        }
        return gson.fromJson(resp.body(), JsonObject.class);
    }

    public int sendLoginRequest(long chatId, UUID uuid, String playerName) {
        String text = "Запрос на вход в Minecraft\n" +
                "Игрок: " + playerName + "\n" +
                "IP: " + KnMikoTGMod.getAuthManager().getIpByUuid(uuid) + "\n\n" +
                "Подтвердить вход?";

        JsonObject approve = new JsonObject();
        approve.addProperty("text", "Подтвердить");
        approve.addProperty("callback_data", "approve:" + uuid);

        JsonObject deny = new JsonObject();
        deny.addProperty("text", "Отклонить");
        deny.addProperty("callback_data", "deny:" + uuid);

        JsonArray row = new JsonArray();
        row.add(approve);
        row.add(deny);
        JsonArray keyboard = new JsonArray();
        keyboard.add(row);
        JsonObject kb = new JsonObject();
        kb.add("inline_keyboard", keyboard);

        JsonObject body = new JsonObject();
        body.addProperty("chat_id", chatId);
        body.addProperty("text", text);
        body.add("reply_markup", kb);

        try {
            JsonObject resp = post("sendMessage", body);
            if (resp != null && resp.has("result")) {
                JsonObject result = resp.getAsJsonObject("result");
                if (result.has("message_id")) return result.get("message_id").getAsInt();
            }
        } catch (Exception e) {
            Log.warn("Ошибка Telegram API (sendMessage): %s", e.getClass().getSimpleName());
        }
        return -1;
    }

    public void sendUnlinkConfirm(long chatId, UUID uuid, String playerName) {
        JsonObject yes = new JsonObject();
        yes.addProperty("text", "Да, отвязать");
        yes.addProperty("callback_data", "unlink_confirm:" + uuid);

        JsonObject no = new JsonObject();
        no.addProperty("text", "Отмена");
        no.addProperty("callback_data", "unlink_cancel:" + uuid);

        JsonArray row = new JsonArray();
        row.add(yes);
        row.add(no);
        JsonArray keyboard = new JsonArray();
        keyboard.add(row);
        JsonObject kb = new JsonObject();
        kb.add("inline_keyboard", keyboard);

        JsonObject body = new JsonObject();
        body.addProperty("chat_id", chatId);
        body.addProperty("text", "Вы уверены, что хотите отвязать Telegram от игрока " + playerName + "?");
        body.add("reply_markup", kb);

        try {
            post("sendMessage", body);
        } catch (Exception e) {
            Log.warn("Ошибка Telegram API (sendUnlinkConfirm): %s", e.getClass().getSimpleName());
        }
    }

    public void sendMessage(long chatId, String text) {
        JsonObject body = new JsonObject();
        body.addProperty("chat_id", chatId);
        body.addProperty("text", text);
        try {
            post("sendMessage", body);
        } catch (Exception e) {
            Log.warn("Ошибка Telegram API (sendMessage): %s", e.getClass().getSimpleName());
        }
    }

    public void editMessage(long chatId, int messageId, String text) {
        JsonObject body = new JsonObject();
        body.addProperty("chat_id", chatId);
        body.addProperty("message_id", messageId);
        body.addProperty("text", text);
        try {
            post("editMessageText", body);
        } catch (Exception e) {
            Log.warn("Ошибка Telegram API (editMessageText): %s", e.getClass().getSimpleName());
        }
    }

    public void answerCallback(String cbId, String text) {
        if (cbId == null || cbId.isEmpty()) return;
        JsonObject body = new JsonObject();
        body.addProperty("callback_query_id", cbId);
        body.addProperty("text", text);
        try {
            post("answerCallbackQuery", body);
        } catch (Exception e) {
            Log.warn("Ошибка Telegram API (answerCallbackQuery): %s", e.getClass().getSimpleName());
        }
    }
}
