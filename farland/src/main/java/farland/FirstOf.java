package farland;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.HolderSet.Direct;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import net.minecraft.world.level.levelgen.feature.stateproviders.RuleBasedBlockStateProvider.Rule;
import org.jetbrains.annotations.Nullable;

public final class FirstOf {
   private static final int NONE = Integer.MAX_VALUE;
   private final int[] dx;
   private final int[] dy;
   private final int[] dz;
   private final int[][] rule;
   @Nullable
   private Marked marked;

   private FirstOf(List<Vec3i> places, List<int[]> rules) {
      this.dx = places.stream().mapToInt(Vec3i::getX).toArray();
      this.dy = places.stream().mapToInt(Vec3i::getY).toArray();
      this.dz = places.stream().mapToInt(Vec3i::getZ).toArray();
      this.rule = rules.toArray(new int[0][]);
   }

   @Nullable
   public static FirstOf of(List<Rule> rules) {
      if (rules.size() < 3) {
         return null;
      } else {
         Marked marked = Marked.of(rules.stream().<BlockPredicate>map(Rule::ifTrue).toList(), 3);

         try {
            Class<?> matching = Class.forName("net.minecraft.world.level.levelgen.blockpredicates.MatchingBlocksPredicate");
            java.lang.reflect.Field blocks = field(matching, HolderSet.class);
            java.lang.reflect.Field offset = field(matching.getSuperclass(), Vec3i.class);
            List<Vec3i> places = new ArrayList<>();
            List<int[]> first = new ArrayList<>();

            for (int i = 0; i < rules.size(); i++) {
               BlockPredicate p = rules.get(i).ifTrue();
               if (p.getClass() != matching || !(blocks.get(p) instanceof Direct<?> set)) {
                  return null;
               }

               Vec3i at = (Vec3i)offset.get(p);
               int k = places.indexOf(at);
               if (k < 0) {
                  k = places.size();
                  places.add(at);
                  int[] none = new int[Numbered.NEXT.get()];
                  Arrays.fill(none, Integer.MAX_VALUE);
                  first.add(none);
               }

               int[] table = first.get(k);

               for (Holder<?> h : set) {
                  int n = ((Numbered)h.value()).farland$number();
                  table[n] = Math.min(table[n], i);
               }
            }

            if (places.size() * 2 > rules.size() && marked == null) {
               return null;
            } else {
               FirstOf out = new FirstOf(places, first);
               out.marked = marked;
               return out;
            }
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var16) {
            return null;
         }
      }
   }

   static java.lang.reflect.Field field(Class<?> in, Class<?> type) throws ReflectiveOperationException {
      for (java.lang.reflect.Field f : in.getDeclaredFields()) {
         if (f.getType() == type && !Modifier.isStatic(f.getModifiers())) {
            f.setAccessible(true);
            return f;
         }
      }

      throw new NoSuchFieldException(type.getName());
   }

   public int find(WorldGenLevel level, BlockPos pos) {
      if (this.marked != null && level instanceof Field f) {
         int i = this.marked.find(f, pos);
         if (i > -2) {
            return i;
         }
      }

      MutableBlockPos p = new MutableBlockPos();
      int best = Integer.MAX_VALUE;

      for (int k = 0; k < this.rule.length; k++) {
         Block b = level.getBlockState(p.set(pos.getX() + this.dx[k], pos.getY() + this.dy[k], pos.getZ() + this.dz[k])).getBlock();
         int n = ((Numbered)b).farland$number();
         int[] table = this.rule[k];
         if (n < table.length && table[n] < best) {
            best = table[n];
         }
      }

      return best == Integer.MAX_VALUE ? -1 : best;
   }
}
