package stilllife.ftfbridge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional: SeedGen Vulkanite 0.1.0. Another version has other names, and then this does nothing. */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.p14867a97.CjGlrTsrlm", remap = false)
abstract class FarGridMixin {
   @Inject(method = "farGrid", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private static void stilllife$finerGround(int step, CallbackInfoReturnable<Integer> cir) {
      int grid = stilllife.ftfbridge.FarGround.grid(step);
      if (grid > 0) {
         cir.setReturnValue(grid);
      }
   }
}
