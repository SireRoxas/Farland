package farland;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.HolderSet.Direct;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import org.jetbrains.annotations.Nullable;

public final class Asked {
   private static final Asked.Node[] NO = new Asked.Node[0];
   private static Class<?> matching;
   private static Class<?> allOf;
   private static Class<?> anyOf;
   private static java.lang.reflect.Field blocks;
   private static java.lang.reflect.Field offset;
   private static java.lang.reflect.Field parts;
   private Vec3i[] places;
   private int first;
   private Asked.Node[][] left;
   private Asked.Node[] unknown;
   @Nullable
   private Marked marked;

   private static boolean in(long[] table, int n) {
      return n >> 6 < table.length && (table[n >> 6] & 1L << n) != 0L;
   }

   private Asked() {
   }

   private int look(WorldGenLevel level, BlockPos pos, MutableBlockPos at, int place) {
      Vec3i o = this.places[place];
      return ((Numbered)level.getBlockState(at.set(pos.getX() + o.getX(), pos.getY() + o.getY(), pos.getZ() + o.getZ())).getBlock()).farland$number();
   }

   public boolean onlyAfar() {
      return this.marked != null;
   }

   public int marked(WorldGenLevel level, BlockPos pos) {
      return level instanceof Field f ? this.marked.find(f, pos) : -2;
   }

   public boolean test(WorldGenLevel level, BlockPos pos) {
      int n = this.look(level, pos, new MutableBlockPos(), this.first);
      Asked.Node[] ask = n < this.left.length ? this.left[n] : this.unknown;
      if (ask.length == 0) {
         return false;
      } else {
         Asked.Ask a = new Asked.Ask(this, level, pos);
         a.known[this.first] = n + 1;

         for (Asked.Node one : ask) {
            if (one.test(a)) {
               return true;
            }
         }

         return false;
      }
   }

   @Nullable
   public static Asked of(BlockPredicate root) {
      try {
         names();
         if (root.getClass() == anyOf) {
            List<BlockPredicate> each = new ArrayList<>();

            for (Object p : (List)parts.get(root)) {
               each.add((BlockPredicate)p);
            }

            Marked marked = Marked.of(each, 4);
            if (marked != null) {
               Asked out = new Asked();
               out.marked = marked;
               return out;
            }
         }

         List<Vec3i> places = new ArrayList<>();
         List<List<Asked.Node>> ways = new ArrayList<>();
         if (root.getClass() == anyOf) {
            for (Object p : (List)parts.get(root)) {
               ways.add(all((BlockPredicate)p, places));
            }
         } else {
            ways.add(all(root, places));
         }

         int[] n = new int[places.size()];
         int leaves = 0;

         for (List<Asked.Node> way : ways) {
            for (int i = 0; i < n.length; i++) {
               int place = i;
               n[i] += way.stream().anyMatch(q -> q instanceof Asked.Leaf l && l.place == place) ? 1 : 0;
            }

            leaves += way.size();
         }

         int first = 0;

         for (int i = 1; i < n.length; i++) {
            first = n[i] > n[first] ? i : first;
         }

         if (n.length != 0 && n[first] * 2 >= ways.size() && leaves >= 2) {
            Asked out = new Asked();
            out.places = places.toArray(new Vec3i[0]);
            out.first = first;
            out.left = new Asked.Node[Numbered.NEXT.get()][];
            Map<List<Integer>, Asked.Node[]> same = new HashMap<>();

            for (int b = -1; b < out.left.length; b++) {
               List<Integer> can = new ArrayList<>();

               for (int w = 0; w < ways.size(); w++) {
                  boolean ok = true;

                  for (Asked.Node q : ways.get(w)) {
                     boolean var10001;
                     label156: {
                        if (q instanceof Asked.Leaf l && l.place == first && (b < 0 || !in(l.table, b))) {
                           var10001 = false;
                           break label156;
                        }

                        var10001 = true;
                     }

                     ok &= var10001;
                  }

                  if (ok) {
                     can.add(w);
                  }
               }

               Asked.Node[] ask = can.isEmpty() ? NO : same.computeIfAbsent(can, k -> k.stream().map(w -> new Asked.All(ways.get(w).stream().filter(qx -> {
                        if (qx instanceof Asked.Leaf lx && lx.place == out.first) {
                           return false;
                        }

                        return true;
                     }).toArray(Asked.Node[]::new))).toArray(Asked.Node[]::new));
               if (b < 0) {
                  out.unknown = ask;
               } else {
                  out.left[b] = ask;
               }
            }

            return out;
         } else {
            return null;
         }
      } catch (RuntimeException | LinkageError | ReflectiveOperationException var15) {
         Farland.LOG.debug("[farland] a list of blocks is asked as always", var15);
         return null;
      }
   }

   private static List<Asked.Node> all(BlockPredicate p, List<Vec3i> places) throws ReflectiveOperationException {
      List<Asked.Node> out = new ArrayList<>();
      if (p.getClass() == allOf) {
         for (Object q : (List)parts.get(p)) {
            out.addAll(all((BlockPredicate)q, places));
         }
      } else {
         out.add(node(p, places));
      }

      return out;
   }

   private static Asked.Node node(BlockPredicate p, List<Vec3i> places) throws ReflectiveOperationException {
      if (p.getClass() == matching && blocks.get(p) instanceof Direct<?> set) {
         Vec3i at = (Vec3i)offset.get(p);
         int k = places.indexOf(at);
         if (k < 0) {
            k = places.size();
            places.add(new Vec3i(at.getX(), at.getY(), at.getZ()));
         }

         long[] table = new long[(Numbered.NEXT.get() >> 6) + 1];

         for (Holder<?> h : set) {
            int n = ((Numbered)h.value()).farland$number();
            table[n >> 6] = table[n >> 6] | 1L << n;
         }

         return new Asked.Leaf(k, table);
      } else if (p.getClass() != anyOf && p.getClass() != allOf) {
         return new Asked.Other(p);
      } else {
         List<Asked.Node> of = new ArrayList<>();

         for (Object q : (List)parts.get(p)) {
            of.add(node((BlockPredicate)q, places));
         }

         Asked.Node[] nodes = of.toArray(new Asked.Node[0]);
         return (Asked.Node)(p.getClass() == anyOf ? new Asked.Any(nodes) : new Asked.All(nodes));
      }
   }

   private static synchronized void names() throws ReflectiveOperationException {
      if (parts == null) {
         matching = Class.forName("net.minecraft.world.level.levelgen.blockpredicates.MatchingBlocksPredicate");
         allOf = Class.forName("net.minecraft.world.level.levelgen.blockpredicates.AllOfPredicate");
         anyOf = Class.forName("net.minecraft.world.level.levelgen.blockpredicates.AnyOfPredicate");
         blocks = FirstOf.field(matching, HolderSet.class);
         offset = FirstOf.field(matching.getSuperclass(), Vec3i.class);
         parts = FirstOf.field(allOf.getSuperclass(), List.class);
      }
   }

   private static record All(Asked.Node[] of) implements Asked.Node {
      @Override
      public boolean test(Asked.Ask a) {
         for (Asked.Node n : this.of) {
            if (!n.test(a)) {
               return false;
            }
         }

         return true;
      }
   }

   private static record Any(Asked.Node[] of) implements Asked.Node {
      @Override
      public boolean test(Asked.Ask a) {
         for (Asked.Node n : this.of) {
            if (n.test(a)) {
               return true;
            }
         }

         return false;
      }
   }

   private static final class Ask {
      final WorldGenLevel level;
      final BlockPos pos;
      final MutableBlockPos at = new MutableBlockPos();
      final int[] known;
      final Asked of;

      Ask(Asked of, WorldGenLevel level, BlockPos pos) {
         this.of = of;
         this.level = level;
         this.pos = pos;
         this.known = new int[of.places.length];
      }

      int block(int place) {
         int n = this.known[place];
         if (n == 0) {
            this.known[place] = n = this.of.look(this.level, this.pos, this.at, place) + 1;
         }

         return n - 1;
      }
   }

   private static record Leaf(int place, long[] table) implements Asked.Node {
      @Override
      public boolean test(Asked.Ask a) {
         return Asked.in(this.table, a.block(this.place));
      }
   }

   private interface Node {
      boolean test(Asked.Ask var1);
   }

   private static record Other(BlockPredicate p) implements Asked.Node {
      @Override
      public boolean test(Asked.Ask a) {
         return this.p.test(a.level, a.pos);
      }
   }
}
