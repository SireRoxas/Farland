package farland.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import farland.Alone;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(ChunkGenerator.class)
abstract class ChunkGeneratorMixin {
   @WrapMethod(method = "applyBiomeDecoration")
   private void farland$alone(WorldGenLevel level, ChunkAccess chunk, StructureManager structures, Operation<Void> original) {
      Alone.decorate((ChunkGenerator)(Object)this, level, chunk, () -> original.call(level, chunk, structures));
   }

   @WrapOperation(
      method = "applyBiomeDecoration",
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/level/levelgen/placement/PlacedFeature;placeWithBiomeCheck(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/world/level/chunk/ChunkGenerator;Lnet/minecraft/util/RandomSource;Lnet/minecraft/core/BlockPos;)Z"
      )
   )
   private boolean farland$grow(PlacedFeature f, WorldGenLevel level, ChunkGenerator gen, RandomSource random, BlockPos pos, Operation<Boolean> original) {
      return Alone.grow(f, () -> original.call(f, level, gen, random, pos));
   }
}
