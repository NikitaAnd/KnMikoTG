package ru.knmiko.tg.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import ru.knmiko.tg.KnMikoTGMod;
import ru.knmiko.tg.auth.AuthManager;

/** Запрещает подбор предметов с земли неавторизованным игрокам. */
@Mixin(ItemEntity.class)
public abstract class ItemEntityMixin {

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void knmikotg$onPickup(Player player, CallbackInfo ci) {
        if (player instanceof ServerPlayer sp) {
            AuthManager auth = KnMikoTGMod.getAuthManager();
            if (auth != null && !auth.isAuthorized(sp.getUUID())) {
                ci.cancel();
            }
        }
    }
}
