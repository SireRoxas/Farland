package stilllife.ftfbridge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Optional, SeedGen Vulkanite 0.1.0: it hides a whole real chunk while any of its sections waits to be built, also one that
 * was on screen already; moving around, that is one square of the ground after another. A chunk once shown stays shown.
 */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.pf410fe80.CNeIqwKxXl", remap = false)
abstract class FarPopInMixin {
   @Inject(method = "mNicJPIglI", at = @At("RETURN"), cancellable = true, require = 0, remap = false)
   private void stilllife$staysShown(int x, int z, CallbackInfoReturnable<Boolean> cir) {
      if (!cir.getReturnValueZ() && stilllife.ftfbridge.FarPopIn.staysShown(this, x, z)) {
         cir.setReturnValue(true);
      }
   }
}
