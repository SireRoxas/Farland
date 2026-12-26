package stilllife.ftfbridge.mixin;

import net.minecraft.world.level.WorldGenLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import stilllife.ftfbridge.FarGround;

@Mixin(targets = "stilllife.ftfbridge.FtfTerrain", remap = false)
abstract class FarScanMixin {
   @Inject(method = "scanGround", at = @At("HEAD"), cancellable = true, require = 0)
   private static void stilllife$bed(WorldGenLevel level, int x, int z, CallbackInfoReturnable<Integer> info) {
      int y = FarGround.bed(level, x, z);
      if (y != Integer.MIN_VALUE) {
         info.setReturnValue(y);
      }
   }
}
