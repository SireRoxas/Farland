package stilllife.ftfbridge.mixin;

import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Threads that draw near far-land tiles ask for the same few biomes over and over: each is worked out once. */
@Mixin(targets = "etcodehome.freeterraforged.world.worldgen.runtime.UnifiedBiomeSource", remap = false)
abstract class FarBiomeMixin {
   @Inject(method = "getNoiseBiome", at = @At("HEAD"), cancellable = true, require = 0)
   private void stilllife$kept(int x, int y, int z, Climate.Sampler sampler, CallbackInfoReturnable<Holder<Biome>> cir) {
      Holder<Biome> biome = stilllife.ftfbridge.FarGround.keptBiome(x, y, z);
      if (biome != null) {
         cir.setReturnValue(biome);
      }
   }

   @Inject(method = "getNoiseBiome", at = @At("RETURN"), require = 0)
   private void stilllife$keep(int x, int y, int z, Climate.Sampler sampler, CallbackInfoReturnable<Holder<Biome>> cir) {
      stilllife.ftfbridge.FarGround.keepBiome(x, y, z, cir.getReturnValue());
   }
}
