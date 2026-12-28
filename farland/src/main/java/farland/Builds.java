package farland;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.levelgen.Beardifier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.placement.ConcentricRingsStructurePlacement;
import org.jetbrains.annotations.Nullable;
import stilllife.ftfbridge.FarGround.Shape;

final class Builds implements Shape {
   private static final int WIDE = 16;
   private static final int REACH = 8;
   private final Land land;
   private final StructureManager real;
   private final ChunkGeneratorStructureState state;
   private final List<StructureSet> sets = new ArrayList<>();
   private final Map<Integer, List<Structure>> steps;
   private final ConcurrentHashMap<Long, Builds.Region> regions = new ConcurrentHashMap<>();
   private volatile boolean broken;
   private static final ThreadLocal<Builds.Around> AROUND = ThreadLocal.withInitial(Builds.Around::new);

   Builds(Land land) {
      this.land = land;
      this.real = land.level.structureManager();
      this.state = land.level.getChunkSource().getGeneratorState();

      for (Holder<StructureSet> set : this.state.possibleStructureSets()) {
         StructureSet s = (StructureSet)set.value();
         if (!(s.placement() instanceof ConcentricRingsStructurePlacement) && s.structures().stream().anyMatch(e -> seen((Structure)e.structure().value()))) {
            this.sets.add(s);
         }
      }

      this.steps = land.level.registryAccess().registryOrThrow(Registries.STRUCTURE).stream().collect(Collectors.groupingBy(sx -> sx.step().ordinal()));
   }

   private static boolean seen(Structure s) {
      Decoration step = s.step();
      return step != Decoration.UNDERGROUND_STRUCTURES
         && step != Decoration.STRONGHOLDS
         && step != Decoration.UNDERGROUND_DECORATION
         && step != Decoration.UNDERGROUND_ORES;
   }

   /** Whoever needs a region helps to look through it: after a jump all threads need the same one, and stood waiting for a single one. */
   private List<Builds.Start> region(int rx, int rz) {
      long key = ChunkPos.asLong(rx, rz);

      while (true) {
         Builds.Region r = this.regions.computeIfAbsent(key, k -> new Builds.Region());
         if (r.all != null) {
            return r.all;
         }

         for (int i = r.next.getAndIncrement(); i < 256; i = r.next.getAndIncrement()) {
            try {
               this.land.go();
               if (!this.broken) {
                  List<Builds.Start> found = new ArrayList<>(0);
                  this.begin(rx * 16 + i % 16, rz * 16 + i / 16, found);
                  r.found[i] = found;
               }
            } catch (LinkageError | RuntimeException var9) {
               if (this.land.over()) {
                  this.regions.remove(key, r);
                  this.land.go();
               }

               this.broken = true;
               Farland.LOG.warn("[farland] No buildings in the distance", var9);
            }

            if (r.left.decrementAndGet() == 0) {
               List<Builds.Start> all = new ArrayList<>();

               for (List<Builds.Start> found : r.found) {
                  if (found != null) {
                     all.addAll(found);
                  }
               }

               r.all = all.isEmpty() ? List.of() : all;
               r.done.countDown();
            }
         }

         try {
            while (!r.done.await(50L, TimeUnit.MILLISECONDS)) {
               this.land.go();
            }
         } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Land.Over();
         }
      }
   }

   private static final class Region {
      final AtomicInteger next = new AtomicInteger();
      final AtomicInteger left = new AtomicInteger(256);
      @SuppressWarnings("unchecked")
      final List<Builds.Start>[] found = new List[256];
      final CountDownLatch done = new CountDownLatch(1);
      @Nullable
      volatile List<Builds.Start> all;
   }

   private void begin(int cx, int cz, List<Builds.Start> out) {
      boolean any = false;

      for (int i = 0; !any && i < this.sets.size(); i++) {
         any = this.sets.get(i).placement().isStructureChunk(this.state, cx, cz);
      }

      if (any) {
         Plot chunk = new Plot(this.land, cx, cz);
         this.land.generator.createStructures(this.land.level.registryAccess(), this.state, this.real, chunk, this.land.level.getStructureManager());

         for (Entry<Structure, StructureStart> e : chunk.getAllStarts().entrySet()) {
            StructureStart s = e.getValue();
            if (s != null && s.isValid() && seen(e.getKey())) {
               out.add(new Builds.Start(s, s.getBoundingBox(), e.getKey().terrainAdaptation() != TerrainAdjustment.NONE));
            }
         }
      }
   }

   private List<Builds.Start> at(int cx, int cz, int more, boolean shaping) {
      List<Builds.Start> out = null;
      int x0 = (cx << 4) - more;
      int z0 = (cz << 4) - more;
      int x1 = (cx << 4) + 15 + more;
      int z1 = (cz << 4) + 15 + more;

      for (int rz = Math.floorDiv(cz - 8, 16); rz <= Math.floorDiv(cz + 8, 16); rz++) {
         for (int rx = Math.floorDiv(cx - 8, 16); rx <= Math.floorDiv(cx + 8, 16); rx++) {
            for (Builds.Start s : this.region(rx, rz)) {
               if ((!shaping || s.shapes) && s.box.intersects(x0, z0, x1, z1)) {
                  if (out == null) {
                     out = new ArrayList<>(2);
                  }

                  out.add(s);
               }
            }
         }
      }

      return out == null ? List.of() : out;
   }

   /** Whether a building stands in this chunk. */
   boolean built(int cx, int cz) {
      return !this.broken && !this.at(cx, cz, 0, false).isEmpty();
   }

   void place(Field field, int step) {
      if (!this.broken) {
         List<Builds.Start> here = this.at(field.cx, field.cz, 0, false);
         List<Structure> all = here.isEmpty() ? null : this.steps.get(step);
         if (all != null) {
            BlockPos origin = Field.origin(this.land, field.cx, field.cz).origin();
            WorldgenRandom random = new WorldgenRandom(new XoroshiroRandomSource(0L));
            long seed = random.setDecorationSeed(this.land.seed, origin.getX(), origin.getZ());
            Builds.Known known = new Builds.Known(here);
            BoundingBox box = new BoundingBox(
               origin.getX(), this.land.minY + 1, origin.getZ(), origin.getX() + 15, this.land.minY + this.land.height - 1, origin.getZ() + 15
            );

            for (int i = 0; i < all.size(); i++) {
               for (Builds.Start s : here) {
                  if (s.start.getStructure() == all.get(i)) {
                     random.setFeatureSeed(seed, i, step);

                     try {
                        field.building = true;
                        synchronized (s.start) {
                           s.start.placeInChunk(field, known, this.land.generator, random, box, new ChunkPos(field.cx, field.cz));
                        }
                     } catch (LinkageError | RuntimeException var21) {
                        this.land.go();
                        if (this.land.woods.failed(String.valueOf(this.land.level.registryAccess().registryOrThrow(Registries.STRUCTURE).getKey(all.get(i))))) {
                           Farland.LOG
                              .warn(
                                 "[farland] {} is not built in the distance",
                                 this.land.level.registryAccess().registryOrThrow(Registries.STRUCTURE).getKey(all.get(i)),
                                 var21
                              );
                        }
                     } finally {
                        field.building = false;
                     }
                  }
               }
            }
         }
      }
   }

   @Nullable
   private Beardifier beard(int cx, int cz) {
      Builds.Around a = AROUND.get();
      long key = ChunkPos.asLong(cx, cz);
      if (a.key != key || a.of != this) {
         List<Builds.Start> near = this.broken ? List.of() : this.at(cx, cz, 12, true);
         a.beard = near.isEmpty() ? null : Beardifier.forStructuresInChunk(new Builds.Known(near), new ChunkPos(cx, cz));
         a.key = key;
         a.of = this;
      }

      return a.beard;
   }

   public boolean shapes(int cx, int cz) {
      return this.beard(cx, cz) != null;
   }

   public int solid(int x, int z, int y) {
      Beardifier beard = this.beard(x >> 4, z >> 4);
      DensityFunction density = this.land.random.router().finalDensity();
      if (beard != null) {
         for (int up = y + 60; up > y; up--) {
            if (this.is(density, beard, x, up, z)) {
               return up;
            }
         }

         int down = y;

         while (down > y - 60 && !this.is(density, beard, x, down, z)) {
            down--;
         }

         return down;
      } else {
         return y < this.land.level.getSeaLevel() - 1
               && y > this.land.level.getSeaLevel() - 32
               && !this.is(density, null, x, y, z)
               && this.is(density, null, x, y - 1, z)
            ? y - 1
            : y;
      }
   }

   private boolean is(DensityFunction density, @Nullable Beardifier beard, int x, int y, int z) {
      SinglePointContext at = new SinglePointContext(x, y, z);
      double more = beard == null ? 0.0 : beard.compute(at);
      return more > -1.0 && density.compute(at) + more > 0.0;
   }

   private static final class Around {
      long key = Long.MIN_VALUE;
      Builds of;
      @Nullable
      Beardifier beard;
   }

   private final class Known extends StructureManager {
      private final List<Builds.Start> here;

      Known(List<Builds.Start> here) {
         super(Builds.this.land.level, Builds.this.land.level.getServer().getWorldData().worldGenOptions(), null);
         this.here = here;
      }

      public List<StructureStart> startsForStructure(ChunkPos pos, Predicate<Structure> which) {
         List<StructureStart> out = new ObjectArrayList();

         for (Builds.Start s : this.here) {
            if (which.test(s.start.getStructure())) {
               out.add(s.start);
            }
         }

         return out;
      }

      public List<StructureStart> startsForStructure(SectionPos pos, Structure structure) {
         return this.startsForStructure(pos.chunk(), s -> s == structure);
      }
   }

   private static record Start(StructureStart start, BoundingBox box, boolean shapes) {
   }
}
