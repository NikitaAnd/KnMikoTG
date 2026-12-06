package ru.knmiko.tg.command;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerPlayer;
import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.auth.AuthManager;
import ru.knmiko.tg.config.ModConfig;
import ru.knmiko.tg.util.TextUtil;

import static net.minecraft.commands.Commands.literal;

/** Игровые команды авторизации: /tg, /login, /register. */
public final class AuthCommands {

    private AuthCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("tg").executes(ctx -> run(ctx.getSource())));
        dispatcher.register(literal("login").executes(ctx -> runLogin(ctx.getSource())));
        dispatcher.register(literal("register").executes(ctx -> run(ctx.getSource())));
    }

    private static int run(CommandSourceStack src) {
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

    private static int runLogin(CommandSourceStack src) {
        ServerPlayer player = src.getPlayer();
        if (player == null) return 0;
        AuthManager auth = KnMikoTGMod.getAuthManager();
        ModConfig cfg = KnMikoTGMod.getConfig();
        if (auth.isAuthorized(player.getUUID())) {
            src.sendSuccess(() -> TextUtil.of(cfg.messages.alreadyAuthorized), false);
            return 1;
        }
        if (auth.isBound(player.getUUID())) {
            long cd = auth.getRemainingCooldownSeconds(player.getUUID());
            if (cd > 0) {
                src.sendSuccess(() -> TextUtil.of("§eПодождите " + cd + " сек. перед повторным запросом."), false);
                return 0;
            }
            auth.markRequestTime(player.getUUID());
            auth.requestLogin(player.getUUID());
        } else {
            run(src);
        }
        return 1;
    }
}
