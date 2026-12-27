package farland.mixin;

import farland.Asked;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(
   targets = {"net.minecraft.world.level.levelgen.blockpredicates.AllOfPredicate", "net.minecraft.world.level.levelgen.blockpredicates.AnyOfPredicate"}
)
abstract class AskedMixin {
   @Unique
   private volatile Object farland$asked;

   @Inject(
      method = {"test(Lnet/minecraft/world/level/WorldGenLevel;Lnet/minecraft/core/BlockPos;)Z"},
      at = {@At("HEAD")},
      cancellable = true
   )
   private void farland$ask(WorldGenLevel level, BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
      Object asked = this.farland$asked;
      if (asked == null) {
         asked = Asked.of((BlockPredicate)this);
         this.farland$asked = asked == null ? (asked = Boolean.FALSE) : asked;
      }

      if (asked instanceof Asked a && a.onlyAfar()) {
         int i = a.marked(level, pos);
         if (i > -2) {
            cir.setReturnValue(i >= 0);
         }

         return;
      }

      if (asked instanceof Asked a) {
         cir.setReturnValue(a.test(level, pos));
      }
   }
}
