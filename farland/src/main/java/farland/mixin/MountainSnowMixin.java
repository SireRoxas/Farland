package farland.mixin;

import farland.Warm;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(
   targets = {"stilllife.ftfbridge.MountainSnow"},
   remap = false
)
abstract class MountainSnowMixin {
   @Inject(
      method = {"chunk"},
      at = {@At("HEAD")},
      cancellable = true,
      require = 0
   )
   private static void farland$warm(WorldGenLevel level, ChunkAccess chunk, CallbackInfo ci) {
      if (Warm.under(chunk.getPos().x, chunk.getPos().z, 300.0F)) {
         ci.cancel();
      }
   }
}
