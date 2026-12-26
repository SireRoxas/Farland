package farland.mixin;

import farland.Afar;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** How far each leaf is from its trunk, for the day somebody fells it: from afar a tenth of all work on trees, and never seen. */
@Mixin(TreeFeature.class)
abstract class TreeFeatureMixin {
   @Inject(method = "updateLeaves", at = @At("HEAD"), cancellable = true)
   private static void farland$leave(LevelAccessor level, BoundingBox box, Set<BlockPos> a, Set<BlockPos> b, Set<BlockPos> c, CallbackInfoReturnable<DiscreteVoxelShape> cir) {
      if (level instanceof Afar) {
         // empty: then no neighbours are told either
         cir.setReturnValue(new BitSetDiscreteVoxelShape(1, 1, 1));
      }
   }
}
