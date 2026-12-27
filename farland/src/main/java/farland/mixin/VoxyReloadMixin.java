package farland.mixin;

import farland.voxy.VoxyBridge;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Before Voxy stops, as for /voxy reload, it waits until nobody has its world any more, and the game stands still meanwhile. Farland only
 * let go of it in a tick, so both waited for ever. The next tick starts it again with the new Voxy.
 */
@Pseudo
@Mixin(targets = "me.cortex.voxy.commonImpl.VoxyCommon", remap = false)
abstract class VoxyReloadMixin {
   @Inject(method = "shutdownInstance", at = @At("HEAD"), require = 0)
   private static void farland$letGo(CallbackInfo ci) {
      VoxyBridge.onDisconnect();
   }
}
