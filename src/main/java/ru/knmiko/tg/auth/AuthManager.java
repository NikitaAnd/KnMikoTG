package ru.knmiko.tg.auth;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.config.ModConfig;
import ru.knmiko.tg.db.DatabaseManager;
import ru.knmiko.tg.telegram.TelegramBot;
import ru.knmiko.tg.util.Log;
import ru.knmiko.tg.util.TextUtil;

import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Потокобезопасный менеджер авторизации, привязки и сессий.
 */
public class AuthManager {

    public enum State { UNAUTHORIZED, PENDING_LOGIN, AUTHORIZED }

    public static final class PendingCode {
        public final UUID uuid;
        public final long expiresAt;

        public PendingCode(UUID uuid, long expiresAt) {
            this.uuid = uuid;
            this.expiresAt = expiresAt;
        }
    }

    public static final class PendingLogin {
        public final UUID uuid;
        public final long telegramUserId;
        public final long chatId;
        public volatile int messageId;
        public final long expiresAt;
        public final AtomicBoolean processed = new AtomicBoolean(false);

        public PendingLogin(UUID uuid, long telegramUserId, long chatId, int messageId, long expiresAt) {
            this.uuid = uuid;
            this.telegramUserId = telegramUserId;
            this.chatId = chatId;
            this.messageId = messageId;
            this.expiresAt = expiresAt;
        }
    }

    private static final long LOGIN_TTL_MS = 120_000L;
    private static final long ATTEMPT_WINDOW_MS = 10 * 60_000L;
    private static final int MAX_USER_ATTEMPTS = 5;
    private static final int MAX_GLOBAL_ATTEMPTS = 25;

    private final SecureRandom random = new SecureRandom();
    private final DatabaseManager db = new DatabaseManager();
    private MinecraftServer server;

    private final Map<UUID, State> states = new ConcurrentHashMap<>();
    private final Map<UUID, Long> sessions = new ConcurrentHashMap<>();
    private final Map<String, Long> ipSessions = new ConcurrentHashMap<>();
    private final Map<UUID, double[]> frozenPos = new ConcurrentHashMap<>();
    private final Map<UUID, Long> joinTime = new ConcurrentHashMap<>();
    private final Map<UUID, String> ipByUuid = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastRequestTime = new ConcurrentHashMap<>();
    private final Map<UUID, String> lastKnownIpByUuid = new ConcurrentHashMap<>();

    // Взаимно однозначная привязка 1:1 (Minecraft UUID <-> Telegram User ID + Chat ID)
    private final Map<UUID, Long> chatByUuid = new ConcurrentHashMap<>();
    private final Map<Long, UUID> uuidByChat = new ConcurrentHashMap<>();
    private final Map<UUID, Long> tgUserByUuid = new ConcurrentHashMap<>();
    private final Map<Long, UUID> uuidByTgUser = new ConcurrentHashMap<>();

    // Коды привязки (одноразовые, с TTL)
    private final Map<String, PendingCode> pendingCodes = new ConcurrentHashMap<>();

    // Активные запросы на вход (1 на игрока)
    private final Map<UUID, PendingLogin> pendingLogins = new ConcurrentHashMap<>();

    // Защита от перебора кодов по Telegram User ID + общий лимит
    private final Map<Long, Deque<Long>> failedAttemptsByUser = new ConcurrentHashMap<>();
    private final Deque<Long> globalFailedAttempts = new ArrayDeque<>();

    public AuthManager() {
        db.loadAll(chatByUuid, uuidByChat, tgUserByUuid, uuidByTgUser);
        db.loadSessions(sessions, ipSessions);
    }

    public void setServer(MinecraftServer s) { this.server = s; }

    public ModConfig getConfig() { return KnMikoTGMod.getConfig(); }

    public boolean isAuthorized(UUID uuid) { return states.getOrDefault(uuid, State.UNAUTHORIZED) == State.AUTHORIZED; }
    public boolean hasPassword(UUID uuid) { return db.hasPassword(uuid); }

    /** Проверяет кулдаун на /tg и /login. Возвращает оставшиеся секунды (0 = можно). */
    public long getRemainingCooldownSeconds(UUID uuid) {
        int cd = getConfig().requestCooldownSeconds;
        if (cd <= 0) return 0;
        Long last = lastRequestTime.get(uuid);
        if (last == null) return 0;
        long elapsed = (System.currentTimeMillis() - last) / 1000L;
        return Math.max(0, cd - elapsed);
    }

    public void markRequestTime(UUID uuid) {
        lastRequestTime.put(uuid, System.currentTimeMillis());
    }
    public boolean isBound(UUID uuid) { return chatByUuid.containsKey(uuid) && tgUserByUuid.containsKey(uuid); }
    public Map<UUID, Long> getChatByUuid() { return chatByUuid; }
    public Map<String, PendingCode> getPendingCodes() { return pendingCodes; }
    public UUID getUuidByChat(long chatId) { return uuidByChat.get(chatId); }
    public UUID getUuidByTgUser(long tgUserId) { return uuidByTgUser.get(tgUserId); }
    public Long getOwnerTgUserId(UUID uuid) { return tgUserByUuid.get(uuid); }
    public Long getOwnerChatId(UUID uuid) { return chatByUuid.get(uuid); }
    public long getSessionExpiry(UUID uuid) { return sessions.getOrDefault(uuid, 0L); }
    public State getState(UUID uuid) { return states.getOrDefault(uuid, State.UNAUTHORIZED); }
    public String getIpByUuid(UUID uuid) { return ipByUuid.getOrDefault(uuid, "unknown"); }

    public String getPlayerName(UUID uuid) {
        if (server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(uuid);
            if (p != null) return p.getName().getString();
        }
        return uuid.toString().substring(0, 8);
    }

    public void onPlayerJoin(ServerPlayer player) {
        UUID uuid = player.getUUID();
        String ip = extractIp(player);
        ModConfig cfg = getConfig();

        if (cfg.blockedIps != null && cfg.blockedIps.contains(ip)) {
            player.connection.disconnect(TextUtil.of("§cВаш IP-адрес заблокирован."));
            return;
        }
        if (cfg.maxAccountsPerIp > 0 && server != null && !"unknown".equals(ip)) {
            long sameIpCount = server.getPlayerList().getPlayers().stream()
                    .filter(p -> !p.getUUID().equals(uuid) && ip.equals(ipByUuid.get(p.getUUID())))
                    .count();
            if (sameIpCount >= cfg.maxAccountsPerIp) {
                player.connection.disconnect(TextUtil.of("§cСлишком много подключений с вашего IP."));
                return;
            }
        }

        ipByUuid.put(uuid, ip);
        joinTime.put(uuid, System.currentTimeMillis());

        if (cfg.notifyNewIp && isBound(uuid)) {
            String prevIp = lastKnownIpByUuid.put(uuid, ip);
            if (prevIp != null && !prevIp.equals(ip)) {
                Long chatId = chatByUuid.get(uuid);
                TelegramBot bot = KnMikoTGMod.getTelegramBot();
                if (chatId != null && bot != null) {
                    bot.sendMessage(chatId, "Внимание: вход в аккаунт " + player.getName().getString() + " с нового IP: " + ip);
                }
            }
        }
        long now = System.currentTimeMillis();

        // Проверяем 24-часовую сессию по IP
        if (cfg.ipSessionsEnabled && ip != null) {
            Long ipExp = ipSessions.get(ip);
            if (ipExp != null && ipExp > now && isBound(uuid)) {
                authorize(player, true);
                return;
            }
        }

        states.put(uuid, State.UNAUTHORIZED);
        if (cfg.blockMovement) {
            frozenPos.put(uuid, new double[]{player.getX(), player.getY(), player.getZ(), player.getYRot(), player.getXRot()});
        }

        if (cfg.features.showTitleOnJoin) {
            player.connection.send(new ClientboundSetTitleTextPacket(TextUtil.of(cfg.messages.joinTitle)));
            player.connection.send(new ClientboundSetSubtitleTextPacket(TextUtil.of(cfg.messages.joinSubtitle)));
        }

        if (isBound(uuid)) {
            requestLogin(uuid);
        } else {
            player.sendSystemMessage(TextUtil.of(cfg.messages.needBindFirst), false);
        }
    }

    public void onPlayerLeave(ServerPlayer player) {
        UUID uuid = player.getUUID();
        frozenPos.remove(uuid);
        joinTime.remove(uuid);
    }

    public void onTick(MinecraftServer srv) {
        long now = System.currentTimeMillis();
        ModConfig cfg = getConfig();

        // Очищаем просроченные коды и запросы входа
        pendingCodes.entrySet().removeIf(e -> e.getValue().expiresAt <= now);
        pendingLogins.entrySet().removeIf(e -> e.getValue().expiresAt <= now);

        for (ServerPlayer p : srv.getPlayerList().getPlayers()) {
            UUID uuid = p.getUUID();
            if (isAuthorized(uuid)) continue;

            // Заморозка позиции
            if (cfg.blockMovement) {
                double[] pos = frozenPos.get(uuid);
                if (pos != null) {
                    p.setDeltaMovement(0, 0, 0);
                    double dx = p.getX() - pos[0];
                    double dy = p.getY() - pos[1];
                    double dz = p.getZ() - pos[2];
                    if (dx * dx + dy * dy + dz * dz > 0.04) {
                        p.connection.teleport(pos[0], pos[1], pos[2], (float) pos[3], (float) pos[4]);
                    }
                }
            }

            // Авто-кик при таймауте
            if (cfg.autoKickSeconds > 0) {
                Long jt = joinTime.get(uuid);
                if (jt != null && (now - jt) > cfg.autoKickSeconds * 1000L) {
                    p.connection.disconnect(TextUtil.of(cfg.messages.autoKick));
                    joinTime.remove(uuid);
                }
            }
        }
    }

    public void authorize(ServerPlayer player, boolean byIp) {
        UUID uuid = player.getUUID();
        ModConfig cfg = getConfig();
        long exp = System.currentTimeMillis() + Math.max(1, cfg.sessionHours) * 3600_000L;

        states.put(uuid, State.AUTHORIZED);
        sessions.put(uuid, exp);
        frozenPos.remove(uuid);
        pendingLogins.remove(uuid);

        String ip = ipByUuid.get(uuid);
        if (ip != null) ipSessions.put(ip, exp);
        db.saveSession(uuid, ip, exp);

        player.sendSystemMessage(TextUtil.of(byIp ? cfg.messages.sessionRestored : cfg.messages.authorized), false);

        if (cfg.features.playSoundOnAuth && cfg.features.authSound != null && !cfg.features.authSound.isEmpty()) {
            try {
                SoundEvent ev = BuiltInRegistries.SOUND_EVENT.getValue(Identifier.parse(cfg.features.authSound));
                if (ev != null) player.level().playSound(null, player.getBlockX(), player.getBlockY(), player.getBlockZ(),
                        ev, SoundSource.MASTER, 1.0f, 1.0f);
            } catch (Exception ignored) { }
        }
        if (cfg.features.logToConsole) {
            Log.info("§aИгрок %s авторизован (%s).", player.getName().getString(), byIp ? "IP-сессия" : "Telegram");
        }
    }

    /** Генерация криптостойкого одноразового кода (минимум 8 цифр, уникальный). */
    public String generateCode(UUID uuid) {
        long now = System.currentTimeMillis();
        pendingCodes.entrySet().removeIf(e -> e.getValue().expiresAt <= now || e.getValue().uuid.equals(uuid));

        int len = Math.max(8, getConfig().binding.codeLength);
        int ttlSec = Math.max(30, getConfig().binding.codeTtlSeconds);
        long expiresAt = now + ttlSec * 1000L;

        String code;
        do {
            StringBuilder sb = new StringBuilder(len);
            for (int i = 0; i < len; i++) sb.append(random.nextInt(10));
            code = sb.toString();
        } while (pendingCodes.containsKey(code));

        pendingCodes.put(code, new PendingCode(uuid, expiresAt));
        return code;
    }

    /** Взаимно однозначная привязка 1:1. */
    public synchronized void linkAccount(UUID uuid, long tgUserId, long chatId) {
        // Удаляем старые связи, если были
        Long oldChat = chatByUuid.remove(uuid);
        if (oldChat != null) uuidByChat.remove(oldChat);
        Long oldTgUser = tgUserByUuid.remove(uuid);
        if (oldTgUser != null) uuidByTgUser.remove(oldTgUser);

        UUID oldUuidByChat = uuidByChat.remove(chatId);
        if (oldUuidByChat != null) {
            chatByUuid.remove(oldUuidByChat);
            tgUserByUuid.remove(oldUuidByChat);
        }
        UUID oldUuidByUser = uuidByTgUser.remove(tgUserId);
        if (oldUuidByUser != null) {
            tgUserByUuid.remove(oldUuidByUser);
            chatByUuid.remove(oldUuidByUser);
        }

        chatByUuid.put(uuid, chatId);
        uuidByChat.put(chatId, uuid);
        tgUserByUuid.put(uuid, tgUserId);
        uuidByTgUser.put(tgUserId, uuid);
        db.saveBinding(uuid, tgUserId, chatId);
    }

    /** Проверка лимита попыток перебора кодов (true = заблокирован). */
    public boolean isRateLimited(long tgUserId) {
        long now = System.currentTimeMillis();
        Deque<Long> userQueue = failedAttemptsByUser.computeIfAbsent(tgUserId, k -> new ArrayDeque<>());
        synchronized (userQueue) {
            while (!userQueue.isEmpty() && now - userQueue.peekFirst() > ATTEMPT_WINDOW_MS) userQueue.pollFirst();
            if (userQueue.size() >= MAX_USER_ATTEMPTS) return true;
        }
        synchronized (globalFailedAttempts) {
            while (!globalFailedAttempts.isEmpty() && now - globalFailedAttempts.peekFirst() > ATTEMPT_WINDOW_MS) {
                globalFailedAttempts.pollFirst();
            }
            return globalFailedAttempts.size() >= MAX_GLOBAL_ATTEMPTS;
        }
    }

    private void recordFailedAttempt(long tgUserId) {
        long now = System.currentTimeMillis();
        Deque<Long> userQueue = failedAttemptsByUser.computeIfAbsent(tgUserId, k -> new ArrayDeque<>());
        synchronized (userQueue) {
            userQueue.addLast(now);
        }
        synchronized (globalFailedAttempts) {
            globalFailedAttempts.addLast(now);
        }
    }

    /** Привязка по одноразовому коду с защитой от перебора. */
    public boolean tryBind(long tgUserId, long chatId, String code) {
        if (code == null || isRateLimited(tgUserId)) return false;

        PendingCode pc = pendingCodes.get(code.trim());
        long now = System.currentTimeMillis();
        if (pc == null || pc.expiresAt <= now) {
            if (pc != null) pendingCodes.remove(code.trim(), pc);
            recordFailedAttempt(tgUserId);
            return false;
        }

        // Одноразовое использование: атомарно забираем код
        if (!pendingCodes.remove(code.trim(), pc)) {
            recordFailedAttempt(tgUserId);
            return false;
        }

        failedAttemptsByUser.remove(tgUserId);
        UUID uuid = pc.uuid;
        linkAccount(uuid, tgUserId, chatId);

        if (server != null) {
            server.execute(() -> {
                ServerPlayer p = server.getPlayerList().getPlayer(uuid);
                if (p != null) {
                    p.sendSystemMessage(TextUtil.of(getConfig().messages.bindingSuccess), false);
                    if (getConfig().binding.requireApprovalAfterBinding) {
                        requestLogin(uuid);
                    } else {
                        authorize(p, false);
                    }
                }
            });
        }
        return true;
    }

    public void requestLogin(UUID uuid) {
        Long chatId = chatByUuid.get(uuid);
        Long tgUserId = tgUserByUuid.get(uuid);
        if (chatId == null || tgUserId == null) return;

        // Аннулируем предыдущий активный запрос
        PendingLogin prev = pendingLogins.remove(uuid);
        if (prev != null) prev.processed.set(true);

        states.put(uuid, State.PENDING_LOGIN);
        TelegramBot bot = KnMikoTGMod.getTelegramBot();
        if (bot != null) {
            String name = getPlayerName(uuid);
            int msgId = bot.sendLoginRequest(chatId, uuid, name);
            if (msgId > 0) {
                pendingLogins.put(uuid, new PendingLogin(uuid, tgUserId, chatId, msgId, System.currentTimeMillis() + LOGIN_TTL_MS));
            }
        }
    }

    public boolean isPendingLogin(UUID uuid, int messageId) {
        PendingLogin pl = pendingLogins.get(uuid);
        if (pl == null) return false;
        if (pl.expiresAt <= System.currentTimeMillis() || pl.processed.get()) {
            pendingLogins.remove(uuid, pl);
            return false;
        }
        return pl.messageId == messageId;
    }

    /** Атомарно подтверждает запрос и выполняет авторизацию в потоке сервера. */
    public boolean approveLogin(UUID uuid, int messageId) {
        PendingLogin pl = pendingLogins.get(uuid);
        if (pl == null || pl.messageId != messageId || pl.expiresAt <= System.currentTimeMillis()) {
            return false;
        }
        if (!pl.processed.compareAndSet(false, true)) {
            return false;
        }
        pendingLogins.remove(uuid, pl);
        if (server != null) {
            server.execute(() -> {
                ServerPlayer p = server.getPlayerList().getPlayer(uuid);
                if (p != null) authorize(p, false);
            });
        }
        return true;
    }

    /** Атомарно отклоняет запрос и кикает игрока в потоке сервера. */
    public boolean denyLogin(UUID uuid, int messageId) {
        PendingLogin pl = pendingLogins.get(uuid);
        if (pl == null || pl.messageId != messageId || pl.expiresAt <= System.currentTimeMillis()) {
            return false;
        }
        if (!pl.processed.compareAndSet(false, true)) {
            return false;
        }
        pendingLogins.remove(uuid, pl);
        states.put(uuid, State.UNAUTHORIZED);
        if (server != null && getConfig().features.autoKickIfDenied) {
            server.execute(() -> {
                ServerPlayer p = server.getPlayerList().getPlayer(uuid);
                if (p != null) p.connection.disconnect(TextUtil.of(getConfig().messages.denied));
            });
        }
        return true;
    }

    public synchronized void resetAccount(UUID uuid) {
        Long chat = chatByUuid.remove(uuid);
        if (chat != null) uuidByChat.remove(chat);
        Long tgUser = tgUserByUuid.remove(uuid);
        if (tgUser != null) uuidByTgUser.remove(tgUser);
        db.deleteBinding(uuid);
        db.deleteSession(uuid);
        db.deletePassword(uuid);

        sessions.remove(uuid);
        pendingLogins.remove(uuid);
        String ip = ipByUuid.get(uuid);
        if (ip != null) ipSessions.remove(ip);
        states.put(uuid, State.UNAUTHORIZED);
        if (server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(uuid);
            if (p != null && getConfig().blockMovement) {
                frozenPos.put(uuid, new double[]{p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()});
            }
        }
    }

    public void forceAuth(UUID uuid) {
        if (server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(uuid);
            if (p != null) { authorize(p, false); return; }
        }
        states.put(uuid, State.AUTHORIZED);
    }

    public void unauth(UUID uuid) {
        states.put(uuid, State.UNAUTHORIZED);
        sessions.remove(uuid);
        db.deleteSession(uuid);
        pendingLogins.remove(uuid);
        if (server != null) {
            ServerPlayer p = server.getPlayerList().getPlayer(uuid);
            if (p != null && getConfig().blockMovement) {
                frozenPos.put(uuid, new double[]{p.getX(), p.getY(), p.getZ(), p.getYRot(), p.getXRot()});
            }
        }
    }

    public boolean registerPassword(ServerPlayer player, String password) {
        UUID uuid = player.getUUID();
        if (hasPassword(uuid)) {
            player.sendSystemMessage(TextUtil.of("§cВы уже зарегистрированы. Используйте §f/login <пароль>"), false);
            return false;
        }
        if (password == null || password.length() < 4 || password.length() > 64) {
            player.sendSystemMessage(TextUtil.of("§cПароль должен быть от 4 до 64 символов."), false);
            return false;
        }
        String hash = hashPassword(password);
        if (hash == null) {
            player.sendSystemMessage(TextUtil.of("§cОшибка при сохранении пароля."), false);
            return false;
        }
        db.savePassword(uuid, hash);
        authorize(player, false);
        return true;
    }

    public boolean loginPassword(ServerPlayer player, String password) {
        UUID uuid = player.getUUID();
        String stored = db.getPasswordHash(uuid);
        if (stored == null) {
            player.sendSystemMessage(TextUtil.of("§cПароль не задан. Зарегистрируйтесь: §f/register <пароль> §cили через §f/tg"), false);
            return false;
        }
        if (verifyPassword(password, stored)) {
            authorize(player, false);
            return true;
        }
        player.sendSystemMessage(TextUtil.of("§cНеверный пароль!"), false);
        return false;
    }

    private String hashPassword(String password) {
        try {
            byte[] salt = new byte[16];
            random.nextBytes(salt);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            byte[] digest = md.digest(password.getBytes(StandardCharsets.UTF_8));
            return toHex(salt) + ":" + toHex(digest);
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean verifyPassword(String password, String stored) {
        try {
            String[] parts = stored.split(":", 2);
            if (parts.length != 2) return false;
            byte[] salt = fromHex(parts[0]);
            byte[] expected = fromHex(parts[1]);
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(salt);
            byte[] actual = md.digest(password.getBytes(StandardCharsets.UTF_8));
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static byte[] fromHex(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) Integer.parseInt(hex.substring(i, i + 2), 16);
        }
        return out;
    }

    private static String extractIp(ServerPlayer p) {
        try {
            SocketAddress addr = p.connection.getRemoteAddress();
            if (addr == null) return "unknown";
            String s = addr.toString();
            int slash = s.indexOf('/');
            if (slash >= 0) s = s.substring(slash + 1);
            int colon = s.lastIndexOf(':');
            if (colon > 0) s = s.substring(0, colon);
            return s;
        } catch (Exception e) {
            return "unknown";
        }
    }
}
