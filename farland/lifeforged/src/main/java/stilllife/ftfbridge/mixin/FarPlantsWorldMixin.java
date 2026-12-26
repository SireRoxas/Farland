package stilllife.ftfbridge.mixin;

import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional, SeedGen Vulkanite 0.1.0: the land its plants grow on, with what the neighbours' plants put there. */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.p14867a97.CjGlrTsrlm$NUSqEwVvqz", remap = false)
abstract class FarPlantsWorldMixin {
   @Inject(method = "at", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private void stilllife$neighbour(int x, int y, int z, CallbackInfoReturnable<BlockState> cir) {
      BlockState s = stilllife.ftfbridge.FarPlants.at(x, y, z);
      if (s != null) {
         cir.setReturnValue(s);
      }
   }

   @Inject(method = "surface", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private void stilllife$over(Heightmap.Types type, int x, int z, CallbackInfoReturnable<Integer> cir) {
      int top = stilllife.ftfbridge.FarPlants.surface(type, x, z);
      if (top != Integer.MIN_VALUE) {
         cir.setReturnValue(top);
      }
   }
}
