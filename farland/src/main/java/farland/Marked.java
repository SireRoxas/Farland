package farland;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap.Entry;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.core.HolderSet.Direct;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.blockpredicates.BlockPredicate;
import org.jetbrains.annotations.Nullable;

public final class Marked {
   private static final int NONE = Integer.MAX_VALUE;
   private static byte[] kinds;
   private final int kind;
   private final int[] dx;
   private final int[] dy;
   private final int[] dz;
   private final long[][] what;
   private final long[] all;

   static int kind(BlockState s) {
      byte[] k = kinds;
      int n = ((Numbered)s.getBlock()).farland$number();
      if (k == null || n >= k.length) {
         k = new byte[Numbered.NEXT.get()];

         for (Block b : BuiltInRegistries.BLOCK) {
            BlockState d = b.defaultBlockState();
            k[((Numbered)b).farland$number()] = (byte)(d.is(BlockTags.LOGS) ? 1 : (d.is(BlockTags.LEAVES) ? 2 : 0));
         }

         kinds = k;
      }

      return k[n];
   }

   private Marked(int kind, List<Vec3i> at, List<long[]> what) {
      this.kind = kind;
      this.dx = at.stream().mapToInt(Vec3i::getX).toArray();
      this.dy = at.stream().mapToInt(Vec3i::getY).toArray();
      this.dz = at.stream().mapToInt(Vec3i::getZ).toArray();
      this.what = what.toArray(new long[0][]);
      this.all = new long[((long[])what.get(0)).length];

      for (long[] w : what) {
         for (int i = 0; i < w.length; i++) {
            this.all[i] = this.all[i] | w[i];
         }
      }
   }

   @Nullable
   static Marked of(List<BlockPredicate> each, int least) {
      if (each.size() < least) {
         return null;
      } else {
         try {
            Class<?> matching = Class.forName("net.minecraft.world.level.levelgen.blockpredicates.MatchingBlocksPredicate");
            java.lang.reflect.Field blocks = FirstOf.field(matching, HolderSet.class);
            java.lang.reflect.Field offset = FirstOf.field(matching.getSuperclass(), Vec3i.class);
            List<Vec3i> at = new ArrayList<>();
            List<long[]> what = new ArrayList<>();
            int kind = 0;

            for (BlockPredicate p : each) {
               if (p.getClass() != matching || !(blocks.get(p) instanceof Direct<?> set)) {
                  return null;
               }

               long[] table = new long[(Numbered.NEXT.get() >> 6) + 1];

               for (Holder<?> h : set) {
                  int k = kind(((Block)h.value()).defaultBlockState());
                  if (k == 0 || kind != 0 && k != kind) {
                     return null;
                  }

                  kind = k;
                  int n = ((Numbered)h.value()).farland$number();
                  table[n >> 6] = table[n >> 6] | 1L << n;
               }

               at.add((Vec3i)offset.get(p));
               what.add(table);
            }

            return kind == 0 ? null : new Marked(kind, at, what);
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var16) {
            return null;
         }
      }
   }

   private static boolean in(long[] table, int n) {
      return n >> 6 < table.length && (table[n >> 6] & 1L << n) != 0L;
   }

   private static int key(int x, int y, int z) {
      return y << 14 | (z & 127) << 7 | x & 127;
   }

   int find(Field field, BlockPos pos) {
      if (!Woods.fast) {
         return -2;
      } else {
         int version = field.grown(this.kind);
         if (version == 0) {
            return -1;
         } else {
            int x0 = field.cx - 1 << 4;
            int z0 = field.cz - 1 << 4;
            int x = pos.getX() - x0;
            int z = pos.getZ() - z0;
            if (x >= -32 && z >= -32 && x < 80 && z < 80) {
               Marked.Found f = field.found.computeIfAbsent(this, kx -> new Marked.Found());
               if (f.version != version) {
                  f.version = version;
                  f.first.clear();

                  for (int i = 0; i < 9; i++) {
                     Plot p = field.plots[i];
                     if (p != null && p.wood + p.leaves != 0) {
                        ObjectIterator var11 = p.built.int2ObjectEntrySet().iterator();

                        while (var11.hasNext()) {
                           Entry<BlockState> e = (Entry<BlockState>)var11.next();
                           int n = ((Numbered)((BlockState)e.getValue()).getBlock()).farland$number();
                           if (in(this.all, n)) {
                              int k = e.getIntKey();
                              int px = (i % 3 << 4) + (k & 15);
                              int pz = (i / 3 << 4) + (k >> 4 & 15);

                              for (int r = 0; r < this.what.length; r++) {
                                 int qx = px - this.dx[r];
                                 int qz = pz - this.dz[r];
                                 if (qx >= -32 && qz >= -32 && qx < 80 && qz < 80 && in(this.what[r], n)) {
                                    f.first.mergeInt(key(qx, (k >> 8) - this.dy[r], qz), r, Math::min);
                                 }
                              }
                           }
                        }
                     }
                  }
               }

               int rx = f.first.get(key(x, pos.getY(), z));
               return rx == Integer.MAX_VALUE ? -1 : rx;
            } else {
               return -2;
            }
         }
      }
   }

   static final class Found {
      int version = -1;
      final Int2IntOpenHashMap first = new Int2IntOpenHashMap();

      Found() {
         this.first.defaultReturnValue(Integer.MAX_VALUE);
      }
   }
}
