package farland.mixin;

import farland.Alone;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(WorldGenRegion.class)
abstract class WorldGenRegionMixin {
   @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
   private void farland$sees(BlockPos p, CallbackInfoReturnable<BlockState> cir) {
      Alone a = Alone.on(this);
      BlockState s = a == null ? null : a.at(p);
      if (s != null) {
         cir.setReturnValue(s);
      }
   }

   @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
   private void farland$seesFluid(BlockPos p, CallbackInfoReturnable<FluidState> cir) {
      Alone a = Alone.on(this);
      BlockState s = a == null ? null : a.at(p);
      if (s != null) {
         cir.setReturnValue(s.getFluidState());
      }
   }

   @Inject(method = "setBlock", at = @At("HEAD"), cancellable = true)
   private void farland$holds(BlockPos p, BlockState s, int flags, int left, CallbackInfoReturnable<Boolean> cir) {
      Alone a = Alone.on(this);
      if (a != null && a.set(p, s)) {
         cir.setReturnValue(true);
      }
   }

   @Inject(method = "getHeight(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", at = @At("RETURN"), cancellable = true)
   private void farland$height(Heightmap.Types type, int x, int z, CallbackInfoReturnable<Integer> cir) {
      Alone a = Alone.on(this);
      if (a != null) {
         cir.setReturnValue(a.height(type, x, z, cir.getReturnValueI()));
      }
   }
}
