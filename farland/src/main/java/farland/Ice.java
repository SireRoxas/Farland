package farland;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.RandomSupport;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.placement.CountPlacement;
import net.minecraft.world.level.levelgen.placement.NoiseBasedCountPlacement;
import net.minecraft.world.level.levelgen.placement.NoiseThresholdCountPlacement;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;
import net.minecraft.world.level.levelgen.placement.RarityFilter;

/**
 * Ice on the sea, for tiles too far out to grow their own chunks. Icebergs are too rare to be in a biome's few sample chunks:
 * each one is grown where the game grows it. Sheets of ice cover all where there are any: the same noise tells where.
 */
final class Ice {
   private static final int KEPT = 1 << 15;

   private record Kind(int step, int index, PlacedFeature feature, boolean sheet, List<PlacementModifier> first) {
   }

   /** One chunk's icebergs over the water, over it and the eight around: y << 12 | z << 6 | x of the highest blocks, or empty. */
   record Bergs(long key, int[] at, BlockState[] states) {
   }

   private static final int[] NONE = {};
   private static final BlockState[] BARE = {};
   private final Land land;
   private final Map<Holder<Biome>, List<Kind>> kinds = new ConcurrentHashMap<>();
   private final AtomicReferenceArray<Bergs> kept = new AtomicReferenceArray<>(KEPT);
   private final PlacementContext anywhere;
   private volatile boolean failed;

   Ice(Land land) {
      this.land = land;
      this.anywhere = new PlacementContext(land.level, land.generator, Optional.empty());
   }

   private List<Kind> of(Holder<Biome> b) {
      return this.kinds.computeIfAbsent(b, k -> {
         List<Kind> out = new ArrayList<>();
         var names = this.land.level.registryAccess().registryOrThrow(Registries.PLACED_FEATURE);
         var lists = this.land.generator.getBiomeGenerationSettings(k).features();
         for (int step = 0; step < lists.size() && step < this.land.steps.size(); step++) {
            for (Holder<PlacedFeature> f : lists.get(step)) {
               var name = names.getKey(f.value());
               boolean sheet = name != null && name.getPath().contains("ice_sheet");
               int i = this.land.steps.get(step).indexMapping().applyAsInt(f.value());
               if (i >= 0 && name != null && (sheet || name.getPath().contains("iceberg"))) {
                  List<PlacementModifier> first = new ArrayList<>();
                  for (PlacementModifier m : f.value().placement()) {
                     if (!(m instanceof RarityFilter || m instanceof CountPlacement || m instanceof NoiseBasedCountPlacement || m instanceof NoiseThresholdCountPlacement)) {
                        break;
                     }

                     first.add(m);
                  }

                  out.add(new Kind(step, i, f.value(), sheet, first));
               }
            }
         }

         return List.copyOf(out);
      });
   }

   /** Its ice is drawn from here, not from its sample chunks. */
   boolean has(Holder<Biome> b) {
      return !this.of(b).isEmpty();
   }

   boolean bergs(Holder<Biome> b) {
      for (Kind k : this.of(b)) {
         if (!k.sheet) {
            return true;
         }
      }

      return false;
   }

   /** Is this place under a sheet of ice? A sheet is many round patches, more where the noise is higher. */
   boolean sheet(Holder<Biome> b, int x, int z) {
      for (Kind k : this.of(b)) {
         if (!k.sheet) {
            continue;
         }

         for (int cz = (z >> 4) - 1; cz <= (z >> 4) + 1; cz++) {
            for (int cx = (x >> 4) - 1; cx <= (x >> 4) + 1; cx++) {
               int n = this.patches(k, cx, cz);
               long h = HashCommon.mix(ChunkPos.asLong(cx, cz) ^ this.land.seed);
               for (int i = 0; i < n; i++) {
                  h = HashCommon.mix(h + i + 1);
                  int dx = (cx << 4) + (int)(h & 15) - x;
                  int dz = (cz << 4) + (int)(h >> 4 & 15) - z;
                  if (dx * dx + dz * dz <= REACH * REACH) {
                     return true;
                  }
               }
            }
         }
      }

      return false;
   }

   /** How far a patch goes: its disks' width and how far they lie from the middle. */
   private static final int REACH = 9;
   private record Patches(long key, Kind kind, int n) {
   }

   private final AtomicReferenceArray<Patches> patches = new AtomicReferenceArray<>(KEPT);

   private int patches(Kind k, int cx, int cz) {
      long key = ChunkPos.asLong(cx, cz);
      int slot = (int)HashCommon.mix(key) & KEPT - 1;
      Patches p = this.patches.get(slot);
      if (p == null || p.key != key || p.kind != k) {
         // of its tries, spread from the depths up, those near enough to the surface: about one in seven
         long n = 1;
         BlockPos at = new BlockPos(cx << 4, this.land.minY, cz << 4);
         for (PlacementModifier m : k.first) {
            n *= m instanceof RarityFilter ? 1 : m.getPositions(this.anywhere, this.anywhere.getLevel().getRandom(), at).count();
         }

         this.patches.set(slot, p = new Patches(key, k, (int)Math.min(12, (n + 2) / 5)));
      }

      return p.n;
   }

   /** Whether anything is left after what comes first: chance and noise, which need no land. */
   private boolean any(Kind k, WorldgenRandom random, BlockPos origin) {
      for (PlacementModifier m : k.first) {
         if (m.getPositions(this.anywhere, random, origin).findAny().isEmpty()) {
            return false;
         }
      }

      return true;
   }

   Bergs at(int cx, int cz, Holder<Biome> near) {
      long key = ChunkPos.asLong(cx, cz);
      int slot = (int)HashCommon.mix(key) & KEPT - 1;
      Bergs b = this.kept.get(slot);
      if (b == null || b.key != key) {
         b = this.grow(key, cx, cz, near);
         this.kept.set(slot, b);
      }

      return b;
   }

   private Bergs grow(long key, int cx, int cz, Holder<Biome> near) {
      Field field = this.grow(cx, cz, near, false);
      // icebergs need open water: where a sheet of ice was first, the game has none
      if (field != null && this.sheets(near)) {
         field = this.grow(cx, cz, near, true);
      }

      return this.read(key, field);
   }

   private boolean sheets(Holder<Biome> b) {
      for (Kind k : this.of(b)) {
         if (k.sheet) {
            return true;
         }
      }

      return false;
   }

   /** Null: nothing. */
   private Field grow(int cx, int cz, Holder<Biome> near, boolean sheets) {
      Field field = null;
      BlockPos origin = SectionPos.of(new ChunkPos(cx, cz), this.land.level.getMinSection()).origin();
      WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(RandomSupport.generateUniqueSeed()));
      long seed = random.setDecorationSeed(this.land.seed, origin.getX(), origin.getZ());
      for (Kind k : this.of(near)) {
         if (k.sheet && !sheets) {
            continue;
         }

         random.setFeatureSeed(seed, k.index, k.step);
         if (!this.any(k, random, origin)) {
            continue;
         }

         if (field == null) {
            field = new Field(this.land, cx, cz);
         }

         random.setFeatureSeed(seed, k.index, k.step);
         try {
            k.feature.placeWithBiomeCheck(field, this.land.generator, random, origin);
         } catch (RuntimeException | LinkageError e) {
            if (!this.failed) {
               this.failed = true;
               Farland.LOG.warn("[farland] icebergs do not float in the distance", e);
            }
         }
      }

      if (field != null) {
         for (Plot p : field.plots) {
            if (p != null && !p.built.isEmpty()) {
               return field;
            }
         }
      }

      return null;
   }

   private Bergs read(long key, Field field) {
      if (field == null) {
         return new Bergs(key, NONE, BARE);
      }

      int sea = this.land.level.getSeaLevel() - 1;
      int[] high = new int[48 * 48];
      BlockState[] states = new BlockState[48 * 48];
      int n = 0;
      for (int i = 0; i < 9; i++) {
         Plot p = field.plots[i];
         if (p != null) {
            for (Int2ObjectMap.Entry<BlockState> e : p.built.int2ObjectEntrySet()) {
               int y = e.getIntKey() >> 8;
               int c = ((i / 3 << 4) + (e.getIntKey() >> 4 & 15)) * 48 + (i % 3 << 4) + (e.getIntKey() & 15);
               if (y >= sea && e.getValue().blocksMotion() && (states[c] == null || y > high[c])) {
                  n += states[c] == null ? 1 : 0;
                  high[c] = y;
                  states[c] = e.getValue();
               }
            }
         }
      }

      int[] at = new int[n];
      BlockState[] what = new BlockState[n];
      n = 0;
      for (int c = 0; c < states.length; c++) {
         if (states[c] != null) {
            at[n] = high[c] << 12 | c / 48 << 6 | c % 48;
            what[n++] = states[c];
         }
      }

      return new Bergs(key, at, what);
   }
}
