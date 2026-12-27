package farland.mixin;

import farland.Cells;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Above the last cell of noise is no cave. To ask there was an error, and after one error the distant land had no caves any more. */
@Mixin(targets = "stilllife.ftfbridge.FarCaves$Shape")
abstract class CaveShapeMixin extends NoiseChunk {
   @Unique
   private boolean farland$above;

   private CaveShapeMixin() {
      super(0, null, 0, 0, null, null, null, null, null);
   }

   @Override
   public void selectCellYZ(int y, int z) {
      this.farland$above = y >= ((Cells)this).farland$cells();
      if (!this.farland$above) {
         super.selectCellYZ(y, z);
      }
   }

   @Inject(method = "state", at = @At("HEAD"), cancellable = true, remap = false)
   private void farland$noneAbove(CallbackInfoReturnable<BlockState> info) {
      if (this.farland$above) {
         info.setReturnValue(null);
      }
   }
}
