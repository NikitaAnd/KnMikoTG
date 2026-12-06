package ru.knmiko.tg.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.server.level.ServerPlayer;

import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.auth.AuthManager;
import ru.knmiko.tg.config.ConfigManager;
import ru.knmiko.tg.config.ModConfig;
import ru.knmiko.tg.util.Log;
import ru.knmiko.tg.util.TextUtil;

import java.util.Map;
import java.util.UUID;

import static net.minecraft.commands.Commands.*;

/** Административные команды. Скрыты от игроков без нужного уровня прав (requires). */
public class AdminCommands {

    public static void register(CommandDispatcher<CommandSourceStack> d) {
        int lvl = KnMikoTGMod.getConfig().admin.requiredPermissionLevel;
        var root = literal("knmikotg")
                .requires(src -> (src.getPlayer() == null || src.getServer().getPlayerList().isOp(src.getPlayer().nameAndId())))
                .executes(ctx -> help(ctx.getSource()));

        root.then(literal("reload").executes(ctx -> reload(ctx.getSource())));
        root.then(literal("list").executes(ctx -> list(ctx.getSource())));
        root.then(literal("pending").executes(ctx -> pending(ctx.getSource())));
        root.then(literal("bot").executes(ctx -> bot(ctx.getSource())));
        root.then(literal("reset").then(argument("target", EntityArgument.player())
                .executes(ctx -> {
                    ctx.getSource().sendSuccess(() -> TextUtil.of("§eДля подтверждения сброса введите: §f/knmikotg reset <игрок> confirm"), false);
                    return 0;
                })
                .then(literal("confirm")
                        .executes(ctx -> reset(ctx.getSource(), EntityArgument.getPlayer(ctx, "target"))))));
        root.then(literal("force").then(argument("target", EntityArgument.player())
                .executes(ctx -> force(ctx.getSource(), EntityArgument.getPlayer(ctx, "target")))));
        root.then(literal("unauth").then(argument("target", EntityArgument.player())
                .executes(ctx -> unauth(ctx.getSource(), EntityArgument.getPlayer(ctx, "target")))));
        root.then(literal("status").then(argument("target", EntityArgument.player())
                .executes(ctx -> status(ctx.getSource(), EntityArgument.getPlayer(ctx, "target")))));

        d.register(root);
    }

    private static int help(CommandSourceStack src) {
        src.sendSuccess(() -> TextUtil.of(
                "§6KnMikoTG — админ команды:\n" +
                        "§7/knmikotg reload — перезагрузить конфиг и секреты\n" +
                        "§7/knmikotg list — привязанные аккаунты\n" +
                        "§7/knmikotg pending — ожидающие привязки\n" +
                        "§7/knmikotg bot — статус бота\n" +
                        "§7/knmikotg reset <игрок> — сбросить TG аккаунт\n" +
                        "§7/knmikotg force <игрок> — принудительно авторизовать\n" +
                        "§7/knmikotg unauth <игрок> — снять авторизацию\n" +
                        "§7/knmikotg status <игрок> — статус"), false);
        return 1;
    }

    private static int reload(CommandSourceStack src) {
        ModConfig cfg = ConfigManager.loadConfig();
        KnMikoTGMod.setConfig(cfg);
        src.sendSuccess(() -> TextUtil.of("§aКонфиг перезагружен."), true);
        Log.info("§aKnMikoTG: конфиг перезагружен (%s)", src.getTextName());
        return 1;
    }

    private static int list(CommandSourceStack src) {
        AuthManager auth = KnMikoTGMod.getAuthManager();
        Map<UUID, Long> map = auth.getChatByUuid();
        StringBuilder sb = new StringBuilder("§6Привязанные аккаунты:\n");
        if (map.isEmpty()) sb.append("§7(нет)");
        for (Map.Entry<UUID, Long> e : map.entrySet()) {
            sb.append("§7- §f").append(auth.getPlayerName(e.getKey()))
                    .append(" §8(чат: §7").append(maskChat(e.getValue())).append("§8)\n");
        }
        src.sendSuccess(() -> TextUtil.of(sb.toString().trim()), false);
        return 1;
    }

    private static int pending(CommandSourceStack src) {
        AuthManager auth = KnMikoTGMod.getAuthManager();
        Map<String, AuthManager.PendingCode> codes = auth.getPendingCodes();
        if (codes.isEmpty()) {
            src.sendSuccess(() -> TextUtil.of("§7Нет ожидающих привязок."), false);
            return 1;
        }
        StringBuilder sb = new StringBuilder("§6Ожидающие привязки:\n");
        for (Map.Entry<String, AuthManager.PendingCode> e : codes.entrySet()) {
            sb.append("§7- код §f").append(e.getKey())
                    .append(" §7→ §f").append(auth.getPlayerName(e.getValue().uuid)).append("\n");
        }
        src.sendSuccess(() -> TextUtil.of(sb.toString().trim()), false);
        return 1;
    }

    private static int bot(CommandSourceStack src) {
        ModConfig cfg = KnMikoTGMod.getConfig();
        boolean hasToken = cfg.botToken != null && !cfg.botToken.isEmpty() && !cfg.botToken.contains("ВАШ_ТОКЕН");
        String masked = hasToken
                ? ("***" + (cfg.botToken.length() > 4 ? cfg.botToken.substring(cfg.botToken.length() - 4) : ""))
                : "§cне задан";
        int count = KnMikoTGMod.getAuthManager().getChatByUuid().size();
        src.sendSuccess(() -> TextUtil.of(cfg.messages.botStatus
                .replace("%bot%", cfg.botUsername)
                .replace("%masked%", masked)
                .replace("%count%", String.valueOf(count))), false);
        return 1;
    }

    private static int reset(CommandSourceStack src, ServerPlayer target) {
        KnMikoTGMod.getAuthManager().resetAccount(target.getUUID());
        src.sendSuccess(() -> TextUtil.of(KnMikoTGMod.getConfig().messages.resetDone
                .replace("%player%", target.getName().getString())), true);
        return 1;
    }

    private static int force(CommandSourceStack src, ServerPlayer target) {
        KnMikoTGMod.getAuthManager().forceAuth(target.getUUID());
        Log.info("§e[ADMIN] %s принудительно авторизовал %s", src.getTextName(), target.getName().getString());
        src.sendSuccess(() -> TextUtil.of(KnMikoTGMod.getConfig().messages.forceAuth
                .replace("%player%", target.getName().getString())), true);
        return 1;
    }

    private static int unauth(CommandSourceStack src, ServerPlayer target) {
        KnMikoTGMod.getAuthManager().unauth(target.getUUID());
        Log.info("§e[ADMIN] %s снял авторизацию с %s", src.getTextName(), target.getName().getString());
        src.sendSuccess(() -> TextUtil.of(KnMikoTGMod.getConfig().messages.unauth
                .replace("%player%", target.getName().getString())), true);
        return 1;
    }

    private static int status(CommandSourceStack src, ServerPlayer target) {
        AuthManager auth = KnMikoTGMod.getAuthManager();
        UUID uuid = target.getUUID();
        StringBuilder sb = new StringBuilder();
        sb.append("§6Статус ").append(target.getName().getString()).append(":\n");
        sb.append("§7Авторизован: ").append(auth.isAuthorized(uuid) ? "§aда" : "§cнет").append("\n");
        sb.append("§7Привязан TG: ").append(auth.isBound(uuid) ? "§aда" : "§cнет").append("\n");
        long exp = auth.getSessionExpiry(uuid);
        sb.append("§7Сессия до: ").append(exp > 0 ? new java.util.Date(exp).toString() : "§7—").append("\n");
        sb.append("§7IP: §f").append(auth.getIpByUuid(uuid));
        src.sendSuccess(() -> TextUtil.of(sb.toString()), false);
        return 1;
    }

    private static String maskChat(long chatId) {
        String s = String.valueOf(chatId);
        if (s.length() <= 4) return "***" + s;
        return "***" + s.substring(s.length() - 4);
    }
}
