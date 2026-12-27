package farland.mixin;

import farland.Afar;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(
   targets = {"dev.kostromdan.mods.simple_snowy_fix.SimpleSnowyFixMod"},
   remap = false
)
abstract class LeafSnowMixin {
   @Inject(
      method = {"placeSnowOnLeaves(Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/BlockPos;)V"},
      at = {@At("HEAD")},
      cancellable = true,
      require = 0
   )
   private static void farland$warm(LevelAccessor level, BlockPos at, BlockPos origin, CallbackInfo ci) {
      if (level instanceof Afar far && far.warm()) {
         ci.cancel();
      }
   }
}
