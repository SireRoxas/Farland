package farland;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.IntRBTreeSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import stilllife.ftfbridge.FarGround;

/**
 * What the game grows on each chunk, grown for real on its real ground. A chunk's things do not see those of the chunks
 * around it, so a chunk always grows the same, whichever is made first; where two chunks' things meet, {@link #rank} decides.
 */
public final class Woods {
   private static final int LAST = GenerationStep.Decoration.TOP_LAYER_MODIFICATION.ordinal();
   private static final int KEPT = Runtime.getRuntime().maxMemory() > 8L << 30 ? 1 << 15 : 1 << 12;

   /** Blocks by place: for a grown chunk x and z are 0..47 over it and the eight around, for a finished one 0..15. */
   record Things(long key, int[] at, BlockState[] states) {
   }

   /** For measuring: what each feature costs. */
   public static final java.util.Map<PlacedFeature, long[]> COST = Boolean.getBoolean("farland.cost") ? new ConcurrentHashMap<>() : null;

   private final Land land;
   private final AtomicReferenceArray<Things> grown = new AtomicReferenceArray<>(KEPT);
   private final AtomicReferenceArray<Things> done = new AtomicReferenceArray<>(KEPT);
   private final ConcurrentHashMap<Long, CountDownLatch> busy = new ConcurrentHashMap<>();
   private final Set<String> failed = ConcurrentHashMap.newKeySet();

   Woods(Land land) {
      this.land = land;
   }

   /** Trunks and ground before leaves before small plants before nothing. The same for both worlds, near and far. */
   public static int rank(BlockState s) {
      return s.isAir() ? 1 : s.hasBlockEntity() ? 5 : s.getBlock() instanceof LeavesBlock ? 3 : s.blocksMotion() ? 4 : 2;
   }

   private interface Maker {
      Things make(int x, int z);
   }

   /** A finished chunk: everything on it, snow too. */
   Things done(int cx, int cz) {
      return this.once(this.done, 1L, cx, cz, this::finish);
   }

   private Things grown(int cx, int cz) {
      return this.once(this.grown, 0L, cx, cz, this::grow);
   }

   private Things once(AtomicReferenceArray<Things> kept, long kind, int cx, int cz, Maker maker) {
      long key = ChunkPos.asLong(cx, cz);
      int slot = (int)HashCommon.mix(key) & KEPT - 1;
      Things t = kept.get(slot);
      if (t != null && t.key == key) {
         return t;
      }

      long id = HashCommon.mix(key) * 2L + kind;
      CountDownLatch mine = new CountDownLatch(1);
      CountDownLatch other = this.busy.putIfAbsent(id, mine);
      if (other != null) {
         try {
            other.await(5L, TimeUnit.SECONDS);
         } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
         }

         t = kept.get(slot);
         return t != null && t.key == key ? t : maker.make(cx, cz);
      }

      try {
         t = kept.get(slot);
         if (t == null || t.key != key) {
            t = maker.make(cx, cz);
            kept.set(slot, t);
         }

         return t;
      } finally {
         this.busy.remove(id, mine);
         mine.countDown();
      }
   }

   private Things grow(int cx, int cz) {
      Field field = new Field(this.land, cx, cz);
      for (int step = 0; step < LAST && step < this.land.steps.size(); step++) {
         this.step(field, step);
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
            for (Int2ObjectMap.Entry<BlockState> e : p.built.int2ObjectEntrySet()) {
               int k = e.getIntKey();
               int x = (i % 3 << 4) + (k & 15);
               int z = (i / 3 << 4) + (k >> 4 & 15);
               FarGround.Ground g = FarGround.at((cx - 1 << 4) + x, (cz - 1 << 4) + z);
               if ((k >> 8) >= g.y() - 12) {
                  at[n] = (k >> 8) << 12 | z << 6 | x;
                  states[n++] = e.getValue();
               }
            }
         }
      }

      return new Things(ChunkPos.asLong(cx, cz), java.util.Arrays.copyOf(at, n), java.util.Arrays.copyOf(states, n));
   }

   private Things finish(int cx, int cz) {
      Things[] around = new Things[9];
      for (int i = 0; i < 9; i++) {
         around[i] = this.grown(cx - 1 + i % 3, cz - 1 + i / 3);
      }

      Field field = new Field(this.land, cx, cz);
      // always the same order, by place in the world: of two equals the later one stays
      for (int i = 0; i < 9; i++) {
         Things t = around[i];
         for (int k = 0; k < t.at.length; k++) {
            int x = (i % 3 - 1 << 4) + (t.at[k] & 63) - 16;
            int z = (i / 3 - 1 << 4) + (t.at[k] >> 6 & 63) - 16;
            if (x >= -16 && x < 32 && z >= -16 && z < 32) {
               Plot p = field.plot(cx + (x >> 4), cz + (z >> 4));
               int key = Plot.key(x, t.at[k] >> 12, z);
               BlockState old = p.built.get(key);
               if (old == null || rank(t.states[k]) >= rank(old)) {
                  p.put(key, t.states[k]);
               }
            }
         }
      }

      this.step(field, LAST);
      Plot p = field.plots[4];
      int[] at = new int[p.built.size()];
      BlockState[] states = new BlockState[at.length];
      int n = 0;
      for (Int2ObjectMap.Entry<BlockState> e : p.built.int2ObjectEntrySet()) {
         at[n] = e.getIntKey();
         states[n++] = e.getValue();
      }

      return new Things(ChunkPos.asLong(cx, cz), at, states);
   }

   private Set<Holder<Biome>> biomes(int cx, int cz) {
      Set<Holder<Biome>> out = new it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet<>();
      for (int qx = cx - 1 << 2; qx < cx + 2 << 2; qx++) {
         for (int qz = cz - 1 << 2; qz < cz + 2 << 2; qz++) {
            int y = FarGround.at((qx << 2) + 2, (qz << 2) + 2).y();
            out.add(this.land.biome(qx, y >> 2, qz));
            out.add(this.land.biome(qx, (y >> 2) + 2, qz));
         }
      }

      out.retainAll(this.land.possible);
      return out;
   }

   private void step(Field field, int step) {
      if (step >= this.land.steps.size()) {
         return;
      }

      FeatureSorter.StepFeatureData data = this.land.steps.get(step);
      IntRBTreeSet run = new IntRBTreeSet();
      if (field.biomes == null) {
         field.biomes = this.biomes(field.cx, field.cz);
      }

      for (Holder<Biome> b : field.biomes) {
         var lists = this.land.generator.getBiomeGenerationSettings(b).features();
         if (step < lists.size()) {
            HolderSet<PlacedFeature> list = lists.get(step);
            for (Holder<PlacedFeature> f : list) {
               int i = data.indexMapping().applyAsInt(f.value());
               if (i >= 0) {
                  run.add(i);
               }
            }
         }
      }

      BlockPos origin = Field.origin(this.land, field.cx, field.cz).origin();
      WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
      long seed = random.setDecorationSeed(this.land.seed, origin.getX(), origin.getZ());
      for (int i : run) {
         random.setFeatureSeed(seed, i, step);
         PlacedFeature f = data.features().get(i);
         long t0 = COST == null ? 0L : System.nanoTime();
         try {
            f.placeWithBiomeCheck(field, this.land.generator, random, origin);
         } catch (RuntimeException | LinkageError e) {
            String name = String.valueOf(this.land.level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.PLACED_FEATURE).getKey(f));
            if (this.failed.add(name)) {
               Farland.LOG.warn("[farland] {} does not grow in the distance", name, e);
            }
         }
         if (COST != null) {
            long[] c = COST.computeIfAbsent(f, k -> new long[2]);
            synchronized (c) {
               c[0] += System.nanoTime() - t0;
               c[1]++;
            }
         }
      }
   }
}
