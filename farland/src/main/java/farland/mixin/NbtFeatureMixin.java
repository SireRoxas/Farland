package farland.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(
   targets = {"com.telepathicgrunt.repurposedstructures.world.features.NbtFeature", "com.telepathicgrunt.repurposedstructures.world.features.NbtDungeon"},
   remap = false
)
abstract class NbtFeatureMixin {
   @WrapMethod(
      method = {"place(Lnet/minecraft/world/level/levelgen/feature/FeaturePlaceContext;)Z"},
      require = 0
   )
   private boolean farland$one(FeaturePlaceContext<?> context, Operation<Boolean> original) {
      synchronized (this) {
         return (Boolean)original.call(new Object[]{context});
      }
   }
}
