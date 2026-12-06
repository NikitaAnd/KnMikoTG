package ru.knmiko.tg.mixin;

import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundChatPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.auth.AuthManager;
import ru.knmiko.tg.command.SecretCommand;
import ru.knmiko.tg.config.ModConfig;
import ru.knmiko.tg.util.TextUtil;

/**
 * Перехватывает:
 *  1. Движение игрока — отменяется, пока игрок не авторизован.
 *  2. Выполнение команд — до авторизации пропускает только разрешённые;
 *     а также незаметно перехватывает секретную команду (без регистрации в диспетчере).
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerPlayNetworkHandlerMixin {

    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void knmikotg$onMove(ServerboundMovePlayerPacket packet, CallbackInfo ci) {
        ModConfig cfg = KnMikoTGMod.getConfig();
        AuthManager auth = KnMikoTGMod.getAuthManager();
        if (cfg != null && cfg.blockMovement && auth != null && !auth.isAuthorized(player.getUUID())) {
            ci.cancel();
        }
    }

    @Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void knmikotg$onContainerClick(ServerboundContainerClickPacket packet, CallbackInfo ci) {
        AuthManager auth = KnMikoTGMod.getAuthManager();
        if (auth != null && !auth.isAuthorized(player.getUUID())) {
            ci.cancel();
        }
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void knmikotg$onPlayerAction(ServerboundPlayerActionPacket packet, CallbackInfo ci) {
        AuthManager auth = KnMikoTGMod.getAuthManager();
        if (auth != null && !auth.isAuthorized(player.getUUID())) {
            var action = packet.getAction();
            if (action == ServerboundPlayerActionPacket.Action.DROP_ITEM
                    || action == ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS
                    || action == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "handleChat", at = @At("HEAD"), cancellable = true)
    private void knmikotg$onChat(ServerboundChatPacket packet, CallbackInfo ci) {
        ModConfig cfg = KnMikoTGMod.getConfig();
        AuthManager auth = KnMikoTGMod.getAuthManager();
        if (cfg != null && cfg.blockChatBeforeAuth && auth != null && !auth.isAuthorized(player.getUUID())) {
            player.sendSystemMessage(TextUtil.of(cfg.messages.notAuthorized), false);
            ci.cancel();
        }
    }

    @Inject(method = "handleChatCommand", at = @At("HEAD"), cancellable = true)
    private void knmikotg$onCommand(ServerboundChatCommandPacket packet, CallbackInfo ci) {
        String raw = packet.command();
        if (raw == null) return;
        String cmd = raw.trim();
        String withSlash = cmd.startsWith("/") ? cmd : "/" + cmd;

        // Скрытая команда — перехватываем до диспетчера (её нет в tab-complete и конфиге)
        if (SecretCommand.matches(withSlash)) {
            SecretCommand.handle(player);
            ci.cancel();
            return;
        }

        AuthManager auth = KnMikoTGMod.getAuthManager();
        ModConfig cfg = KnMikoTGMod.getConfig();
        if (auth == null || cfg == null) return;

        if (!auth.isAuthorized(player.getUUID())) {
            String base = cmd.split("\\s+")[0].toLowerCase();
            if (base.startsWith("/")) base = base.substring(1);
            boolean allowed = false;
            if (cfg.allowedCommands != null) {
                for (String a : cfg.allowedCommands) {
                    if (a != null && a.equalsIgnoreCase(base)) {
                        allowed = true;
                        break;
                    }
                }
            }
            if (!allowed) {
                player.sendSystemMessage(TextUtil.of(cfg.messages.commandBlocked), false);
                ci.cancel();
            }
        }
    }
}
