package farland.mixin;

import farland.Cells;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;

/** FreeTerraForged lets the noise end at the land's height, and tells nobody. */
@Mixin(NoiseChunk.class)
abstract class NoiseHeightMixin implements Cells {
   @Shadow
   @Final
   int cellCountY;

   @Override
   public int farland$cells() {
      return this.cellCountY;
   }
}
