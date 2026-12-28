package farland.mixin;

import farland.voxy.VoxyLodTree;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldSection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Neo-Voxy makes the surface of coarse land anew from the explored chunks below it, and for that asks its storage for each of them: up to 4096
 * for one tile, every half a minute. Where all land is Farland's there is none to be found.
 */
@Mixin(value = WorldEngine.class, remap = false)
abstract class VoxySearchMixin {
   @Inject(method = "requestSurfaceMigration", at = @At("HEAD"), cancellable = true, require = 0)
   private void farland$nothingThere(WorldSection section, CallbackInfo ci) {
      VoxyLodTree.RealChunks real = VoxyLodTree.realIfSeedgen((WorldEngine)(Object)this);
      if (real != null && !real.any(section.lvl, section.x, section.z)) {
         ci.cancel();
      }
   }
}
