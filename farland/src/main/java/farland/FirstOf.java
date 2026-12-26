package farland;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.stateproviders.RuleBasedBlockStateProvider;
import org.jetbrains.annotations.Nullable;

/**
 * Still Life's cliffs find their rock with a list of some hundred rules, "if there is this block beside it, this one", one
 * after the other for each block. They ask about the same few places: here each place is looked at once.
 */
public final class FirstOf {
   private static final int NONE = Integer.MAX_VALUE;
   private final int[] dx;
   private final int[] dy;
   private final int[] dz;
   /** By place and block: the first rule that wants it there. */
   private final int[][] rule;

   private FirstOf(List<Vec3i> places, List<int[]> rules) {
      this.dx = places.stream().mapToInt(Vec3i::getX).toArray();
      this.dy = places.stream().mapToInt(Vec3i::getY).toArray();
      this.dz = places.stream().mapToInt(Vec3i::getZ).toArray();
      this.rule = rules.toArray(new int[0][]);
   }

   /** Null: not only rules of this kind. */
   @Nullable
   public static FirstOf of(List<RuleBasedBlockStateProvider.Rule> rules) {
      if (rules.size() < 3) {
         return null;
      }

      try {
         Class<?> matching = Class.forName("net.minecraft.world.level.levelgen.blockpredicates.MatchingBlocksPredicate");
         Field blocks = field(matching, HolderSet.class);
         Field offset = field(matching.getSuperclass(), Vec3i.class);
         List<Vec3i> places = new ArrayList<>();
         List<int[]> first = new ArrayList<>();
         for (int i = 0; i < rules.size(); i++) {
            BlockPredicate p = rules.get(i).ifTrue();
            if (p.getClass() != matching || !(blocks.get(p) instanceof HolderSet.Direct<?> set)) {
               return null;
            }

            Vec3i at = (Vec3i)offset.get(p);
            int k = places.indexOf(at);
            if (k < 0) {
               k = places.size();
               places.add(at);
               int[] none = new int[Numbered.NEXT.get()];
               java.util.Arrays.fill(none, NONE);
               first.add(none);
            }

            int[] table = first.get(k);
            for (Holder<?> h : set) {
               int n = ((Numbered)h.value()).farland$number();
               table[n] = Math.min(table[n], i);
            }
         }

         return places.size() * 2 > rules.size() ? null : new FirstOf(places, first);
      } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
         return null;
      }
   }

   static Field field(Class<?> in, Class<?> type) throws ReflectiveOperationException {
      for (Field f : in.getDeclaredFields()) {
         if (f.getType() == type && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
            f.setAccessible(true);
            return f;
         }
      }

      throw new NoSuchFieldException(type.getName());
   }

   /** The number of the first rule that holds, or -1. */
   public int find(WorldGenLevel level, BlockPos pos) {
      BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
      int best = NONE;
      for (int k = 0; k < this.rule.length; k++) {
         Block b = level.getBlockState(p.set(pos.getX() + this.dx[k], pos.getY() + this.dy[k], pos.getZ() + this.dz[k])).getBlock();
         int n = ((Numbered)b).farland$number();
         int[] table = this.rule[k];
         if (n < table.length && table[n] < best) {
            best = table[n];
         }
      }

      return best == NONE ? -1 : best;
   }
}
