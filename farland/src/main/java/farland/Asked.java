package farland;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import org.jetbrains.annotations.Nullable;

/**
 * A plant's or cliff's "may I stand here?": often some seventy lists of "this block here, and air there, and there", tried
 * a hundred times per patch. They all begin with the same place, and most fail there. The answers are the same, each place
 * is only looked at once, and only those lists are read that the first block allows.
 */
public final class Asked {
   private interface Node {
      boolean test(Ask a);
   }

   private static final class Ask {
      final WorldGenLevel level;
      final BlockPos pos;
      final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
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

   private record Leaf(int place, long[] table) implements Node {
      @Override
      public boolean test(Ask a) {
         return in(this.table, a.block(this.place));
      }
   }

   private record Other(BlockPredicate p) implements Node {
      @Override
      public boolean test(Ask a) {
         return this.p.test(a.level, a.pos);
      }
   }

   private record All(Node[] of) implements Node {
      @Override
      public boolean test(Ask a) {
         for (Node n : this.of) {
            if (!n.test(a)) {
               return false;
            }
         }

         return true;
      }
   }

   private record Any(Node[] of) implements Node {
      @Override
      public boolean test(Ask a) {
         for (Node n : this.of) {
            if (n.test(a)) {
               return true;
            }
         }

         return false;
      }
   }

   private static boolean in(long[] table, int n) {
      return n >> 6 < table.length && (table[n >> 6] & 1L << n) != 0L;
   }

   private static final Node[] NO = new Node[0];
   private static Class<?> matching;
   private static Class<?> allOf;
   private static Class<?> anyOf;
   private static Field blocks;
   private static Field offset;
   private static Field parts;

   private Vec3i[] places;
   /** The place looked at first, and by the block there what is left to ask, one of which has to hold. */
   private int first;
   private Node[][] left;
   private Node[] unknown;

   private Asked() {
   }

   private int look(WorldGenLevel level, BlockPos pos, BlockPos.MutableBlockPos at, int place) {
      Vec3i o = this.places[place];
      return ((Numbered)level.getBlockState(at.set(pos.getX() + o.getX(), pos.getY() + o.getY(), pos.getZ() + o.getZ())).getBlock()).farland$number();
   }

   public boolean test(WorldGenLevel level, BlockPos pos) {
      int n = this.look(level, pos, new BlockPos.MutableBlockPos(), this.first);
      Node[] ask = n < this.left.length ? this.left[n] : this.unknown;
      if (ask.length == 0) {
         return false;
      }

      Ask a = new Ask(this, level, pos);
      a.known[this.first] = n + 1;
      for (Node one : ask) {
         if (one.test(a)) {
            return true;
         }
      }

      return false;
   }

   /** Null: nothing to be gained. */
   @Nullable
   public static Asked of(BlockPredicate root) {
      try {
         names();
         List<Vec3i> places = new ArrayList<>();
         // one of these, each all of those
         List<List<Node>> ways = new ArrayList<>();
         if (root.getClass() == anyOf) {
            for (Object p : (List<?>)parts.get(root)) {
               ways.add(all((BlockPredicate)p, places));
            }
         } else {
            ways.add(all(root, places));
         }

         int[] n = new int[places.size()];
         int leaves = 0;
         for (List<Node> way : ways) {
            for (int i = 0; i < n.length; i++) {
               int place = i;
               n[i] += way.stream().anyMatch(q -> q instanceof Leaf l && l.place == place) ? 1 : 0;
            }

            leaves += way.size();
         }

         int first = 0;
         for (int i = 1; i < n.length; i++) {
            first = n[i] > n[first] ? i : first;
         }

         if (n.length == 0 || n[first] * 2 < ways.size() || leaves < 2) {
            return null;
         }

         Asked out = new Asked();
         out.places = places.toArray(new Vec3i[0]);
         out.first = first;
         out.left = new Node[Numbered.NEXT.get()][];
         java.util.Map<List<Integer>, Node[]> same = new java.util.HashMap<>();
         for (int b = -1; b < out.left.length; b++) {
            List<Integer> can = new ArrayList<>();
            for (int w = 0; w < ways.size(); w++) {
               boolean ok = true;
               for (Node q : ways.get(w)) {
                  ok &= !(q instanceof Leaf l) || l.place != first || b >= 0 && in(l.table, b);
               }

               if (ok) {
                  can.add(w);
               }
            }

            Node[] ask = can.isEmpty() ? NO : same.computeIfAbsent(can, k -> k.stream().map(w -> (Node)new All(ways.get(w).stream()
               .filter(q -> !(q instanceof Leaf l) || l.place != out.first).toArray(Node[]::new))).toArray(Node[]::new));
            if (b < 0) {
               out.unknown = ask;
            } else {
               out.left[b] = ask;
            }
         }

         return out;
      } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
         Farland.LOG.debug("[farland] a list of blocks is asked as always", e);
         return null;
      }
   }

   private static List<Node> all(BlockPredicate p, List<Vec3i> places) throws ReflectiveOperationException {
      List<Node> out = new ArrayList<>();
      if (p.getClass() == allOf) {
         for (Object q : (List<?>)parts.get(p)) {
            out.addAll(all((BlockPredicate)q, places));
         }
      } else {
         out.add(node(p, places));
      }

      return out;
   }

   private static Node node(BlockPredicate p, List<Vec3i> places) throws ReflectiveOperationException {
      if (p.getClass() == matching && blocks.get(p) instanceof HolderSet.Direct<?> set) {
         Vec3i at = (Vec3i)offset.get(p);
         int k = places.indexOf(at);
         if (k < 0) {
            k = places.size();
            places.add(new Vec3i(at.getX(), at.getY(), at.getZ()));
         }

         long[] table = new long[(Numbered.NEXT.get() >> 6) + 1];
         for (Holder<?> h : set) {
            int n = ((Numbered)h.value()).farland$number();
            table[n >> 6] |= 1L << n;
         }

         return new Leaf(k, table);
      }

      if (p.getClass() == anyOf || p.getClass() == allOf) {
         List<Node> of = new ArrayList<>();
         for (Object q : (List<?>)parts.get(p)) {
            of.add(node((BlockPredicate)q, places));
         }

         Node[] nodes = of.toArray(new Node[0]);
         return p.getClass() == anyOf ? new Any(nodes) : new All(nodes);
      }

      return new Other(p);
   }

   private static synchronized void names() throws ReflectiveOperationException {
      if (parts == null) {
         String in = "net.minecraft.world.level.levelgen.blockpredicates.";
         matching = Class.forName(in + "MatchingBlocksPredicate");
         allOf = Class.forName(in + "AllOfPredicate");
         anyOf = Class.forName(in + "AnyOfPredicate");
         blocks = FirstOf.field(matching, HolderSet.class);
         offset = FirstOf.field(matching.getSuperclass(), Vec3i.class);
         parts = FirstOf.field(allOf.getSuperclass(), List.class);
      }
   }
}
