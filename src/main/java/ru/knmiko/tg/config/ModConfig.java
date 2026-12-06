package ru.knmiko.tg.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Конфиг мода (config/knmikotg.json).
 * Полностью настраивается: токен бота, юзернейм, сообщения, таймауты и всё остальное.
 */
public class ModConfig {

    /** Токен Telegram-бота (от @BotFather). */
    public String botToken = "ВАШ_ТОКЕН_ОТ_BOTFATHER";

    /** Юзернейм вашего Telegram-бота (без @). */
    public String botUsername = "KnMikoTGBot";

    /** Язык интерфейных сообщений (заготовка под ru). */
    public String language = "ru";

    /** Время жизни сессии авторизации в часах (по умолчанию 24). */
    public int sessionHours = 24;

    /** Авто-авторизация по IP: если кто-то с этого IP уже входил, кнопку нажимать не надо. */
    public boolean ipSessionsEnabled = true;

    /** Запрещать движение до авторизации. */
    public boolean blockMovement = true;

    /** Запрещать взаимодействия (блоки, сущности, предметы) до авторизации. */
    public boolean blockInteractions = true;

    /** Авто-кик через N секунд, если не авторизовался (0 = выключено). */
    public int autoKickSeconds = 0;

    /** Максимум игроков с одного IP одновременно (0 = без лимита). */
    public int maxAccountsPerIp = 3;

    /** Чёрный список IP-адресов. */
    public List<String> blockedIps = new ArrayList<>();

    /** Запрещать публичный чат до авторизации. */
    public boolean blockChatBeforeAuth = true;

    /** Запрещать урон неавторизованным игрокам. */
    public boolean blockDamageBeforeAuth = true;

    /** Уведомлять в Telegram при входе с нового IP. */
    public boolean notifyNewIp = true;

    /** Кулдаун на повторный запрос входа/привязки (/tg, /login) в секундах (0 = выключено). */
    public int requestCooldownSeconds = 30;

    /** Команды, разрешённые ДО авторизации (регистр не важен). */
    public List<String> allowedCommands = new ArrayList<>(Arrays.asList(
            "tg", "login", "register", "help", "msg", "tell", "me"
    ));

    public BindingConfig binding = new BindingConfig();
    public Messages messages = new Messages();
    public AdminConfig admin = new AdminConfig();
    public Features features = new Features();

    public static class BindingConfig {
        /** Длина цифрового кода привязки. */
        public int codeLength = 6;
        /** Время жизни кода привязки в секундах. */
        public int codeTtlSeconds = 300;
        /** Требовать подтверждение кнопкой сразу после привязки (по умолчанию нет). */
        public boolean requireApprovalAfterBinding = false;
    }

    public static class AdminConfig {
        /** Уровень прав, нужный для админ-команд /knmikotg. */
        public int requiredPermissionLevel = 4;
    }

    public static class Features {
        /** Проигрывать звук при успешной авторизации. */
        public boolean playSoundOnAuth = true;
        /** Показывать заголовок на экране при входе. */
        public boolean showTitleOnJoin = true;
        /** Логировать события авторизации в консоль. */
        public boolean logToConsole = true;
        /** Кикать при нажатии «Отклонить» в боте. */
        public boolean autoKickIfDenied = true;
        /** Звук авторизации (идентификатор звука Minecraft). */
        public String authSound = "entity.player.levelup";
    }

    public static class Messages {
        public String[] bindInfo = new String[]{
                "§6§lПривязка Telegram-аккаунта",
                "§71. Откройте бота §b@%bot%",
                "§72. Отправьте ему код: §e%code%"
        };
        public String joinTitle = "§6Авторизация";
        public String joinSubtitle = "§eВведите §f/tg §eи привяжите аккаунт";
        public String notAuthorized = "§cВы не авторизованы. Доступны только команды авторизации.";
        public String commandBlocked = "§cКоманда §f/%cmd% §cнедоступна до авторизации.";
        public String alreadyAuthorized = "§aВы уже авторизованы.";
        public String tgInfoUnbound = "§6Привязка аккаунта\n§7Откройте Telegram и напишите боту: §b@%bot%\n§7Отправьте команду §f/start§7, затем этот код:\n§6» §f%code% §6«\n§7Код действует %ttl% сек.";
        public String tgInfoBound = "§aВаш аккаунт привязан. Запрос на вход отправлен в Telegram.";
        public String loginRequestSent = "§aЗапрос на вход отправлен. Подтвердите вход в боте @%bot%.";
        public String bindingSuccess = "§aАккаунт успешно привязан и вы авторизованы!";
        public String codeGenerated = "§6Ваш код привязки: §f%code%";
        public String needBindFirst = "§cСначала привяжите аккаунт командой §f/tg";
        public String authorized = "§aДобро пожаловать! Вы авторизованы.";
        public String sessionRestored = "§aСессия восстановлена по IP. Добро пожаловать!";
        public String denied = "§cВладелец Telegram отклонил вход. Вы будете отключены.";
        public String autoKick = "§cВремя на авторизацию истекло. Подключитесь позже.";
        public String resetDone = "§aПривязка Telegram сброшена для игрока %player%.";
        public String forceAuth = "§aИгрок %player% принудительно авторизован.";
        public String unauth = "§eИгрок %player% деавторизован.";
        public String botStatus = "§6Бот @%bot% §7(токен: %masked%) §7| привязано аккаунтов: %count%";
    }

    /** Подстраховка: заполняем null-поля значениями по умолчанию после загрузки. */
    public void sanitize() {
        if (botUsername == null) botUsername = "KnMikoTGBot";
        if (language == null) language = "ru";
        if (blockedIps == null) blockedIps = new ArrayList<>();
        if (allowedCommands == null) allowedCommands = new ArrayList<>(Arrays.asList("tg", "login", "register", "help"));
        if (binding == null) binding = new BindingConfig();
        if (messages == null) messages = new Messages();
        if (admin == null) admin = new AdminConfig();
        if (features == null) features = new Features();
        if (sessionHours < 1) sessionHours = 24;
        if (autoKickSeconds < 0) autoKickSeconds = 0;
    }
}
