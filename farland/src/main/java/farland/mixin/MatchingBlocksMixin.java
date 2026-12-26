package farland.mixin;

import farland.Numbered;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Still Life's plants ask this tens of thousands of times per chunk, of lists of dozens of blocks: a quarter of all growing. */
@Mixin(targets = "net.minecraft.world.level.levelgen.blockpredicates.MatchingBlocksPredicate")
abstract class MatchingBlocksMixin {
   @Unique
   private volatile long[] farland$table;

   @Redirect(method = "test(Lnet/minecraft/world/level/block/state/BlockState;)Z", at = @At(value = "INVOKE",
      target = "Lnet/minecraft/world/level/block/state/BlockState;is(Lnet/minecraft/core/HolderSet;)Z"))
   private boolean farland$is(BlockState state, HolderSet<Block> blocks) {
      if (!(blocks instanceof HolderSet.Direct<Block>)) {
         // a tag: may still change
         return state.is(blocks);
      }

      long[] table = this.farland$table;
      if (table == null) {
         table = new long[(Numbered.NEXT.get() >> 6) + 1];
         for (Holder<Block> b : blocks) {
            int n = ((Numbered)b.value()).farland$number();
            table[n >> 6] |= 1L << n;
         }

         this.farland$table = table;
      }

      int n = ((Numbered)state.getBlock()).farland$number();
      return n >> 6 < table.length && (table[n >> 6] & 1L << n) != 0L;
   }
}
