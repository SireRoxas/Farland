package farland.mixin;

import farland.FirstOf;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;
import net.minecraft.world.level.levelgen.feature.stateproviders.RuleBasedBlockStateProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RuleBasedBlockStateProvider.class)
abstract class RulesMixin {
   @Shadow
   @Final
   private BlockStateProvider fallback;
   @Shadow
   @Final
   private List<RuleBasedBlockStateProvider.Rule> rules;
   @Unique
   private volatile Object farland$first;

   @Inject(method = "getState", at = @At("HEAD"), cancellable = true)
   private void farland$find(WorldGenLevel level, RandomSource random, BlockPos pos, CallbackInfoReturnable<BlockState> cir) {
      Object first = this.farland$first;
      if (first == null) {
         first = FirstOf.of(this.rules);
         this.farland$first = first == null ? first = Boolean.FALSE : first;
      }

      if (first instanceof FirstOf f) {
         int i = f.find(level, pos);
         cir.setReturnValue(i < 0 ? this.fallback.getState(random, pos) : this.rules.get(i).then().getState(random, pos));
      }
   }
}
