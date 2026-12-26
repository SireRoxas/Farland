package stilllife.ftfbridge.mixin;

import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(NoiseBasedChunkGenerator.class)
abstract class FarGroundMixin {
   @Inject(method = "getBaseColumn", at = @At("HEAD"), cancellable = true, require = 0)
   private void stilllife$farGround(int x, int z, LevelHeightAccessor level, RandomState random, CallbackInfoReturnable<NoiseColumn> cir) {
      NoiseColumn column = stilllife.ftfbridge.FarGround.column(this, x, z, level, random);
      if (column != null) {
         cir.setReturnValue(column);
      }
   }
}
