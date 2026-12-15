package io.ksmc.bridge.vanilla.mixin;

import io.ksmc.bridge.vanilla.PlayerPermissions;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.PermissionSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Attache l'identité du joueur à ses droits. Facultatif : si Minecraft change, seules les commandes de base ne sont plus gérées. */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerMixin {
    @Inject(method = "permissions", at = @At("RETURN"), cancellable = true, require = 0)
    private void ksmc$identify(CallbackInfoReturnable<PermissionSet> result) {
        PermissionSet original = result.getReturnValue();
        if (original != null && !(original instanceof PlayerPermissions)) {
            result.setReturnValue(new PlayerPermissions(((ServerPlayer) (Object) this).getUUID(), original));
        }
    }
}
