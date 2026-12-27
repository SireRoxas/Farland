package farland.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import farland.Afar;
import net.minecraft.world.level.WorldGenLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

@Pseudo
@Mixin(
   targets = {"net.countered.terrainslabs.generation.SlabFeature"},
   remap = false
)
abstract class SlabsMixin {
   @WrapOperation(
      method = {"generateSlabs"},
      at = {@At(
         value = "INVOKE",
         target = "Lnet/minecraft/world/level/WorldGenLevel;getMinBuildHeight()I"
      )},
      require = 0
   )
   private int farland$floor(WorldGenLevel level, Operation<Integer> original) {
      return level instanceof Afar far ? far.floor() : (Integer)original.call(new Object[]{level});
   }
}
