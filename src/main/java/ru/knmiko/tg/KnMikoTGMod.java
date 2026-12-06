package ru.knmiko.tg;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import ru.knmiko.tg.auth.AuthManager;
import ru.knmiko.tg.command.AdminCommands;
import ru.knmiko.tg.command.AuthCommands;
import ru.knmiko.tg.config.ConfigManager;
import ru.knmiko.tg.config.ModConfig;
import ru.knmiko.tg.telegram.TelegramBot;
import ru.knmiko.tg.util.Log;

public class KnMikoTGMod implements ModInitializer {

    public static final String MOD_ID = "knmikotg";

    private static ModConfig config;
    private static AuthManager authManager;
    private static TelegramBot telegramBot;
    private static MinecraftServer server;

    @Override
    public void onInitialize() {
        Log.info("§6=============================================");
        Log.info("§b      " + ModInfo.NAME + " §7v" + ModInfo.VERSION);
        Log.info("§7   Авторизация через Telegram для Minecraft");
        Log.info("§6=============================================");

        config = ConfigManager.loadConfig();
        authManager = new AuthManager();

        registerEvents();
        registerCommands();

        if (TelegramBot.isValidTokenFormat(config.botToken)) {
            telegramBot = new TelegramBot(config.botToken.trim(), config.botUsername);
            telegramBot.start();
            Log.info("§aTelegram бот запущен: @%s", config.botUsername);
        } else {
            Log.warn("§eТокен Telegram не задан или некорректен в config/knmikotg.json. Бот не запущен.");
        }
    }

    private void registerEvents() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            if (authManager != null) authManager.setServer(s);
            Log.info("§aСервер запущен, мод %s активен.", ModInfo.NAME);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {
            if (telegramBot != null) telegramBot.stop();
        });

        ServerPlayConnectionEvents.JOIN.register((handler, sender, srv) ->
                authManager.onPlayerJoin(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, srv) ->
                authManager.onPlayerLeave(handler.getPlayer()));

        ServerTickEvents.END_SERVER_TICK.register(srv -> authManager.onTick(srv));

        // Блокировка взаимодействий для неавторизованных игроков
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> denyIfUnauth(player));
        AttackBlockCallback.EVENT.register((player, world, hand, pos, dir) -> denyIfUnauth(player));
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> denyIfUnauth(player));
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> denyIfUnauth(player));
        UseItemCallback.EVENT.register((player, world, hand) -> denyIfUnauth(player));
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer sp
                    && config != null && config.blockDamageBeforeAuth
                    && authManager != null && !authManager.isAuthorized(sp.getUUID())) {
                return false;
            }
            return true;
        });
    }

    private static InteractionResult denyIfUnauth(Player player) {
        if (player instanceof ServerPlayer sp
                && authManager != null && !authManager.isAuthorized(sp.getUUID())) {
            return InteractionResult.FAIL;
        }
        return InteractionResult.PASS;
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> {
            AuthCommands.register(dispatcher);
            AdminCommands.register(dispatcher);
        });
    }

    // ---------- Геттеры ----------
    public static ModConfig getConfig() { return config; }
    public static AuthManager getAuthManager() { return authManager; }
    public static TelegramBot getTelegramBot() { return telegramBot; }
    public static MinecraftServer getServer() { return server; }

    public static void setConfig(ModConfig c) { config = c; }
}
