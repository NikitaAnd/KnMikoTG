package ru.knmiko.tg.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.auth.AuthManager;
import ru.knmiko.tg.config.ModConfig;
import ru.knmiko.tg.util.TextUtil;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Игровые команды авторизации: /tg, /login [пароль], /register [пароль]. */
public final class AuthCommands {

    private AuthCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("tg").executes(ctx -> runTg(ctx.getSource())));

        dispatcher.register(literal("login")
                .executes(ctx -> runLogin(ctx.getSource(), null))
                .then(argument("password", StringArgumentType.greedyString())
                        .executes(ctx -> runLogin(ctx.getSource(), StringArgumentType.getString(ctx, "password")))));

        dispatcher.register(literal("register")
                .executes(ctx -> runRegister(ctx.getSource(), null))
                .then(argument("password", StringArgumentType.greedyString())
                        .executes(ctx -> runRegister(ctx.getSource(), StringArgumentType.getString(ctx, "password")))));
    }

    private static int runTg(CommandSourceStack src) {
        ServerPlayer player = src.getPlayer();
        if (player == null) {
            src.sendSuccess(() -> TextUtil.of("§cКоманда только для игроков."), false);
            return 0;
        }
        AuthManager auth = KnMikoTGMod.getAuthManager();
        ModConfig cfg = KnMikoTGMod.getConfig();
        if (auth.isAuthorized(player.getUUID())) {
            src.sendSuccess(() -> TextUtil.of(cfg.messages.alreadyAuthorized), false);
            return 1;
        }
        long cd = auth.getRemainingCooldownSeconds(player.getUUID());
        if (cd > 0) {
            src.sendSuccess(() -> TextUtil.of("§eПодождите " + cd + " сек. перед повторным запросом."), false);
            return 0;
        }
        auth.markRequestTime(player.getUUID());
        if (auth.isBound(player.getUUID())) {
            auth.requestLogin(player.getUUID());
            return 1;
        }
        String code = auth.generateCode(player.getUUID());
        for (String line : cfg.messages.bindInfo) {
            player.sendSystemMessage(TextUtil.of(line
                    .replace("%bot%", cfg.botUsername)
                    .replace("%code%", code)), false);
        }
        return 1;
    }

    private static int runRegister(CommandSourceStack src, String password) {
        ServerPlayer player = src.getPlayer();
        if (player == null) return 0;
        AuthManager auth = KnMikoTGMod.getAuthManager();
        ModConfig cfg = KnMikoTGMod.getConfig();
        if (auth.isAuthorized(player.getUUID())) {
            src.sendSuccess(() -> TextUtil.of(cfg.messages.alreadyAuthorized), false);
            return 1;
        }
        if (password == null || password.isBlank()) {
            player.sendSystemMessage(TextUtil.of("§eИспользование: §f/register <пароль> §eили привяжите Telegram командой §f/tg"), false);
            return 0;
        }
        return auth.registerPassword(player, password.trim()) ? 1 : 0;
    }

    private static int runLogin(CommandSourceStack src, String password) {
        ServerPlayer player = src.getPlayer();
        if (player == null) return 0;
        AuthManager auth = KnMikoTGMod.getAuthManager();
        ModConfig cfg = KnMikoTGMod.getConfig();
        if (auth.isAuthorized(player.getUUID())) {
            src.sendSuccess(() -> TextUtil.of(cfg.messages.alreadyAuthorized), false);
            return 1;
        }
        if (password != null && !password.isBlank()) {
            return auth.loginPassword(player, password.trim()) ? 1 : 0;
        }
        if (auth.isBound(player.getUUID())) {
            long cd = auth.getRemainingCooldownSeconds(player.getUUID());
            if (cd > 0) {
                src.sendSuccess(() -> TextUtil.of("§eПодождите " + cd + " сек. перед повторным запросом."), false);
                return 0;
            }
            auth.markRequestTime(player.getUUID());
            auth.requestLogin(player.getUUID());
            return 1;
        }
        if (auth.hasPassword(player.getUUID())) {
            player.sendSystemMessage(TextUtil.of("§eВведите: §f/login <пароль>"), false);
        } else {
            runTg(src);
        }
        return 1;
    }
}
