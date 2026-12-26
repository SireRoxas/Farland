package stilllife.ftfbridge.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional, SeedGen Vulkanite 0.1.0: the neighbours' plants are there only while a chunk's plants grow. */
@Pseudo
@Mixin(targets = "mobius.seedgen.p8a6867cc.CyGtSyQeFJ", remap = false)
abstract class FarPlantsRunMixin {
   @Inject(method = "run", at = @At("HEAD"), require = 0, remap = false)
   private void stilllife$grow(CallbackInfoReturnable<Object> cir) {
      stilllife.ftfbridge.FarPlants.growing(true);
   }

   @Inject(method = "run", at = @At("RETURN"), require = 0, remap = false)
   private void stilllife$grown(CallbackInfoReturnable<Object> cir) {
      stilllife.ftfbridge.FarPlants.growing(false);
   }
}
