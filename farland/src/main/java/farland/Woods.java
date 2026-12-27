package farland;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.IntBidirectionalIterator;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap.Entry;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.FeatureSorter.StepFeatureData;
import net.minecraft.world.level.block.HugeMushroomBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.SnowAndFreezeFeature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import stilllife.ftfbridge.FarGround;
import stilllife.ftfbridge.FarGround.Ground;

public final class Woods {
   private static final int LAST = Decoration.TOP_LAYER_MODIFICATION.ordinal();
   private static final int KEPT = Runtime.getRuntime().maxMemory() > 8589934592L ? '耀' : 4096;
   public static volatile Map<PlacedFeature, long[]> COST = Boolean.getBoolean("farland.cost") ? new ConcurrentHashMap<>() : null;
   private final Land land;
   private final AtomicReferenceArray<Woods.Things> grown = new AtomicReferenceArray<>(KEPT);
   private final AtomicReferenceArray<Woods.Things> done = new AtomicReferenceArray<>(KEPT);
   private final ConcurrentHashMap<Long, CountDownLatch> busy = new ConcurrentHashMap<>();
   private final Set<String> failed = ConcurrentHashMap.newKeySet();
   private final ConcurrentHashMap<PlacedFeature, Woods.Habit> habits = new ConcurrentHashMap<>();
   private final AtomicReferenceArray<Woods.Things> crowns = new AtomicReferenceArray<>(KEPT);
   static volatile boolean fast = true;
   private final ConcurrentHashMap<PlacedFeature, Boolean> snowy = new ConcurrentHashMap<>();

   Woods(Land land) {
      this.land = land;
   }

   public static int rank(BlockState s) {
      return s.isAir() ? 1 : (s.hasBlockEntity() ? 5 : (s.getBlock() instanceof LeavesBlock ? 3 : (s.blocksMotion() ? 4 : 2)));
   }

   boolean failed(String what) {
      return this.failed.add(what);
   }

   Woods.Things done(int cx, int cz) {
      return this.once(this.done, 1L, cx, cz, this::finish);
   }

   private Woods.Things grown(int cx, int cz) {
      return this.once(this.grown, 0L, cx, cz, this::grow);
   }

   private Woods.Things once(AtomicReferenceArray<Woods.Things> kept, long kind, int cx, int cz, Woods.Maker maker) {
      long key = ChunkPos.asLong(cx, cz);
      int slot = (int)HashCommon.mix(key) & KEPT - 1;
      Woods.Things t = kept.get(slot);
      if (t != null && t.key == key) {
         return t;
      } else {
         long id = HashCommon.mix(key) * 4L + kind;
         CountDownLatch mine = new CountDownLatch(1);
         CountDownLatch other = this.busy.putIfAbsent(id, mine);
         if (other != null) {
            try {
               other.await(5L, TimeUnit.SECONDS);
            } catch (InterruptedException var19) {
               Thread.currentThread().interrupt();
            }

            t = kept.get(slot);
            return t != null && t.key == key ? t : maker.make(cx, cz);
         } else {
            Woods.Things e;
            try {
               t = kept.get(slot);
               if (t == null || t.key != key) {
                  t = maker.make(cx, cz);
                  kept.set(slot, t);
               }

               e = t;
            } finally {
               this.busy.remove(id, mine);
               mine.countDown();
            }

            return e;
         }
      }
   }

   static boolean big(BlockState s) {
      return s.getBlock() instanceof LeavesBlock || s.is(BlockTags.LOGS) || s.getBlock() instanceof HugeMushroomBlock;
   }

   Woods.Things crowns(int cx, int cz) {
      return this.once(this.crowns, 2L, cx, cz, (x, z) -> this.grow(x, z, true));
   }

   public static long[] check(Land land, int[][] chunks) {
      long[] out = new long[4];
      land.open(true);

      try {
         for (int round = 0; round < 2; round++) {
            for (int[] c : chunks) {
               for (int k = 0; k < 2; k++) {
                  fast = k == 0;
                  land.woods.finish(c[0], c[1]);
               }
            }
         }

         for (int[] c : chunks) {
            Woods.Things[] two = new Woods.Things[2];

            for (int k = 0; k < 2; k++) {
               fast = k == 0;
               long t = System.nanoTime();
               two[k] = land.woods.grow(c[0], c[1]);
               Woods.Things top = land.woods.finish(c[0], c[1]);
               out[2 + k] = out[2 + k] + (System.nanoTime() - t);
               two[k] = both(two[k], top);
            }

            Map<Integer, BlockState> a = new HashMap<>();

            for (int i = 0; i < two[0].at.length; i++) {
               a.put(two[0].at[i], two[0].states[i]);
            }

            out[0] += (long)two[1].at.length;

            for (int i = 0; i < two[1].at.length; i++) {
               if (a.remove(two[1].at[i]) != two[1].states[i]) {
                  out[1]++;
               }
            }

            out[1] += (long)a.size();
         }
      } finally {
         fast = true;
         FarGround.end();
      }

      out[2] /= 1000000L;
      out[3] /= 1000000L;
      return out;
   }

   private static Woods.Things both(Woods.Things a, Woods.Things b) {
      int n = a.at.length;
      int[] at = Arrays.copyOf(a.at, n + b.at.length);
      BlockState[] states = Arrays.copyOf(a.states, n + b.at.length);

      for (int i = 0; i < b.at.length; i++) {
         at[n + i] = ~b.at[i];
         states[n + i] = b.states[i];
      }

      return new Woods.Things(a.key, at, states);
   }

   private Woods.Things grow(int cx, int cz) {
      return this.grow(cx, cz, false);
   }

   private Woods.Things grow(int cx, int cz, boolean trees) {
      Field field = new Field(this.land, cx, cz);

      for (int step = 0; step < LAST; step++) {
         this.land.go();
         this.land.builds.place(field, step);
         this.step(field, step, trees);
      }

      int n = 0;

      for (Plot p : field.plots) {
         n += p == null ? 0 : p.built.size();
      }

      int[] at = new int[n];
      BlockState[] states = new BlockState[n];
      n = 0;

      for (int i = 0; i < 9; i++) {
         Plot p = field.plots[i];
         if (p != null) {
            ObjectIterator var10 = p.built.int2ObjectEntrySet().iterator();

            while (var10.hasNext()) {
               Entry<BlockState> e = (Entry<BlockState>)var10.next();
               int k = e.getIntKey();
               int x = (i % 3 << 4) + (k & 15);
               int z = (i / 3 << 4) + (k >> 4 & 15);
               Ground g = Field.land((cx - 1 << 4) + x, (cz - 1 << 4) + z);
               if (k >> 8 >= g.y() - 12) {
                  at[n] = k >> 8 << 12 | z << 6 | x;
                  states[n++] = (BlockState)e.getValue();
               }
            }
         }
      }

      return new Woods.Things(ChunkPos.asLong(cx, cz), Arrays.copyOf(at, n), Arrays.copyOf(states, n));
   }

   private Woods.Things finish(int cx, int cz) {
      Woods.Things[] around = new Woods.Things[9];

      for (int i = 0; i < 9; i++) {
         around[i] = this.grown(cx - 1 + i % 3, cz - 1 + i / 3);
      }

      Field field = new Field(this.land, cx, cz);

      for (int i = 0; i < 9; i++) {
         Woods.Things t = around[i];

         for (int k = 0; k < t.at.length; k++) {
            int x = (i % 3 - 1 << 4) + (t.at[k] & 63) - 16;
            int z = (i / 3 - 1 << 4) + (t.at[k] >> 6 & 63) - 16;
            if (x >= -16 && x < 32 && z >= -16 && z < 32) {
               Plot p = field.plot(cx + (x >> 4), cz + (z >> 4));
               int key = Plot.key(x, t.at[k] >> 12, z);
               BlockState old = (BlockState)p.built.get(key);
               if (old == null || rank(t.states[k]) >= rank(old)) {
                  p.put(key, t.states[k]);
               }
            }
         }
      }

      this.step(field, LAST, false);
      Plot p = field.plots[4];
      int[] at = new int[p.built.size()];
      BlockState[] states = new BlockState[at.length];
      int n = 0;
      ObjectIterator var18 = p.built.int2ObjectEntrySet().iterator();

      while (var18.hasNext()) {
         Entry<BlockState> e = (Entry<BlockState>)var18.next();
         at[n] = e.getIntKey();
         states[n++] = (BlockState)e.getValue();
      }

      return new Woods.Things(ChunkPos.asLong(cx, cz), at, states);
   }

   private Set<Holder<Biome>> biomes(int cx, int cz) {
      Set<Holder<Biome>> out = new ReferenceOpenHashSet();

      for (int qx = cx - 1 << 2; qx < cx + 2 << 2; qx++) {
         for (int qz = cz - 1 << 2; qz < cz + 2 << 2; qz++) {
            int y = Field.land((qx << 2) + 2, (qz << 2) + 2).y();
            out.add(this.land.biome(qx, y >> 2, qz));
            out.add(this.land.biome(qx, (y >> 2) + 2, qz));
         }
      }

      out.retainAll(this.land.possible);
      return out;
   }

   private boolean snowy(PlacedFeature f) {
      return this.snowy.computeIfAbsent(f, k -> {
         Feature<?> kind = ((ConfiguredFeature)k.feature().value()).feature();
         return kind instanceof SnowAndFreezeFeature || kind.getClass().getSimpleName().equals("DecorateSnowFeature");
      });
   }

   private void step(Field field, int step, boolean trees) {
      if (step < this.land.steps.size()) {
         StepFeatureData data = this.land.steps.get(step);
         IntRBTreeSet run = new IntRBTreeSet();
         if (field.biomes == null) {
            field.biomes = this.biomes(field.cx, field.cz);
         }

         for (Holder<Biome> b : field.biomes) {
            List<HolderSet<PlacedFeature>> lists = this.land.generator.getBiomeGenerationSettings(b).features();
            if (step < lists.size()) {
               for (Holder<PlacedFeature> f : lists.get(step)) {
                  int i = data.indexMapping().applyAsInt((PlacedFeature)f.value());
                  if (i >= 0) {
                     run.add(i);
                  }
               }
            }
         }

         BlockPos origin = Field.origin(this.land, field.cx, field.cz).origin();
         WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
         long seed = random.setDecorationSeed(this.land.seed, origin.getX(), origin.getZ());
         IntBidirectionalIterator var27 = run.iterator();

         while (var27.hasNext()) {
            int i = (Integer)var27.next();
            random.setFeatureSeed(seed, i, step);
            PlacedFeature fx = (PlacedFeature)data.features().get(i);
            if (!fast || !this.snowy(fx) || !field.warm()) {
               Woods.Habit habit = this.habits.computeIfAbsent(fx, k -> new Woods.Habit());
               if ((!fast || !habit.buried()) && (!trees || !habit.small())) {
                  field.highest = Integer.MIN_VALUE;
                  int all = field.all;
                  int big = field.big;
                  Map<PlacedFeature, long[]> cost = COST;
                  long t0 = cost == null ? 0L : System.nanoTime();

                  try {
                     fx.placeWithBiomeCheck(field, this.land.generator, random, origin);
                  } catch (LinkageError | RuntimeException var23) {
                     this.land.go();
                     String name = String.valueOf(this.land.level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE).getKey(fx));
                     if (this.failed.add(name)) {
                        Farland.LOG.warn("[farland] {} does not grow in the distance", name, var23);
                     }
                  }

                  if (habit.seen == 0) {
                     if (step <= Decoration.UNDERGROUND_DECORATION.ordinal() && (field.highest == Integer.MIN_VALUE || field.highest < field.floor() + 3)) {
                        habit.asked++;
                     } else {
                        habit.seen = 1;
                     }
                  }

                  if (habit.big == 0 && habit.runs <= 2000) {
                     habit.runs++;
                     habit.all = habit.all + (field.all - all);
                     habit.big = habit.big + (field.big - big);
                  }

                  if (cost != null) {
                     long[] c = cost.computeIfAbsent(fx, k -> new long[2]);
                     synchronized (c) {
                        c[0] += System.nanoTime() - t0;
                        c[1]++;
                     }
                  }
               }
            }
         }
      }
   }

   private static final class Habit {
      int runs;
      int all;
      int big;
      int seen;
      int asked;

      boolean buried() {
         return this.seen == 0 && this.asked > 2000;
      }

      boolean small() {
         return this.big == 0 && (this.all > 200 || this.runs > 2000);
      }
   }

   private interface Maker {
      Woods.Things make(int var1, int var2);
   }

   static record Things(long key, int[] at, BlockState[] states) {
   }
}
