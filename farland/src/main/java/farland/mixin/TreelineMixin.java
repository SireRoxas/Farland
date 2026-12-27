package farland.mixin;

import farland.Warm;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(
   targets = {"stilllife.ftfbridge.TerrainSpec"},
   remap = false
)
abstract class TreelineMixin {
   @Inject(
      method = {"treelineShift(Lstilllife/ftfbridge/TerrainSpec$Probe;Letcodehome/freeterraforged/world/worldgen/GeneratorContext;JII)F"},
      at = {@At("HEAD")},
      cancellable = true,
      require = 0
   )
   private void farland$far(@Coerce Object probe, @Coerce Object ctx, long seed, int x, int z, CallbackInfoReturnable<Float> cir) {
      if (Warm.under(x >> 4, z >> 4, 500.0F)) {
         cir.setReturnValue(0.0F);
      }
   }
}
