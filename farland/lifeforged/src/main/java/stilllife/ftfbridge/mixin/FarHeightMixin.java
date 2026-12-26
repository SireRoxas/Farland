package stilllife.ftfbridge.mixin;

import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional, SeedGen Vulkanite 0.1.0: the height its far land is drawn at. FreeTerraForged answers one block below what it builds. */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.p14867a97.CAzWbESgtw", remap = false)
abstract class FarHeightMixin {
   @Inject(method = "mvwEzvkfgC", at = @At("RETURN"), cancellable = true, require = 0, remap = false)
   private static void stilllife$asBuilt(
      ChunkGenerator generator, int x, int z, Heightmap.Types type, LevelHeightAccessor level, RandomState random, CallbackInfoReturnable<Integer> cir
   ) {
      int built = stilllife.ftfbridge.FarGround.built(generator, x, z, type, level, random, cir.getReturnValueI());
      if (built != cir.getReturnValueI()) {
         cir.setReturnValue(built);
      }
   }
}
