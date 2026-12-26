package stilllife.ftfbridge.mixin;

import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional, SeedGen Vulkanite 0.1.0: its tree learner takes Terrain Slabs' ground slabs for parts of trees, which joins whole hillsides. */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.p85bada23.CcYOkVfiAB", remap = false)
abstract class FarTreesMixin {
   @Inject(method = "mPBBfqrpEh", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private void stilllife$slabsAreGround(BlockState state, CallbackInfoReturnable<Boolean> cir) {
      if (stilllife.ftfbridge.FarGround.groundSlab(state)) {
         cir.setReturnValue(false);
      }
   }
}
