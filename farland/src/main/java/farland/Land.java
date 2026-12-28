package farland;

import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.FeatureSorter.StepFeatureData;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import org.jetbrains.annotations.Nullable;
import stilllife.ftfbridge.FarCaves;
import stilllife.ftfbridge.FarGround;
import stilllife.ftfbridge.FarCaves.Cut;

public final class Land {
   public final ServerLevel level;
   public final TerraForgedChunkGenerator generator;
   public final RandomState random;
   public final long seed;
   public final int minY;
   public final int height;
   final Registry<Biome> biomes;
   final Set<Holder<Biome>> possible;
   final List<StepFeatureData> steps;
   final Drifts drifts = new Drifts(this);
   final Stands stands = new Stands();
   final Woods woods;
   final Builds builds;
   final Ice ice;
   private final FarCaves caves;
   private final int cliff;
   public volatile boolean openCaves = true;
   private final java.util.ArrayList<Land.Lesson> lessons = new java.util.ArrayList<>();
   private final Map<Holder<Biome>, List<Long>> asked = new ConcurrentHashMap<>();
   private final Map<Holder<Biome>, AtomicInteger> open = new ConcurrentHashMap<>();
   /** So many threads may learn what grows where, at most: goes by the setting for threads. */
   public static volatile int helpers = 4;
   private volatile Thread[] pupils;
   private volatile boolean closed;

   private Land(ServerLevel level, TerraForgedChunkGenerator generator) throws ReflectiveOperationException {
      this.level = level;
      this.generator = generator;
      this.random = level.getChunkSource().randomState();
      this.seed = level.getSeed();
      this.minY = level.getMinBuildHeight();
      this.height = level.getHeight();
      this.biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
      this.possible = generator.getBiomeSource().possibleBiomes();
      this.steps = FarGround.features(generator);
      this.woods = new Woods(this);
      this.builds = new Builds(this);
      this.ice = new Ice(this);
      this.cliff = generator.generatorContext().map(c -> c.preset == null ? 85 : (int)(c.preset.surface().scree().rockSteepness * 100.0F)).orElse(85);
      this.caves = new FarCaves(level, (NoiseGeneratorSettings)generator.generatorSettings().value(), this.random);
   }

   @Nullable
   public static Land ofOverworld(ServerLevel level) {
      if (level != null
         && Level.OVERWORLD.equals(level.dimension())
         && level.getChunkSource().getGenerator() instanceof TerraForgedChunkGenerator g
         && !g.plan().isEmpty()
         && !g.generatorContext().isEmpty()) {
         try {
            return new Land(level, g);
         } catch (RuntimeException | ReflectiveOperationException var3) {
            Farland.LOG.error("[farland] This world's land could not be read", var3);
            return null;
         }
      } else {
         return null;
      }
   }

   boolean learning(Holder<Biome> biome) {
      AtomicInteger n = this.open.get(biome);
      return n != null && n.get() > 0;
   }

   void learn(Holder<Biome> biome, int cx, int cz) {
      List<Long> before = this.asked.computeIfAbsent(biome, b -> new CopyOnWriteArrayList<>());
      if (!this.closed && before.size() < 24) {
         synchronized (before) {
            for (long at : before) {
               if (Math.abs((int)at - cx) + Math.abs((int)(at >> 32) - cz) < 12) {
                  return;
               }
            }

            before.add((long)cz << 32 | (long)cx & 4294967295L);
         }

         AtomicInteger open = this.open.computeIfAbsent(biome, b -> new AtomicInteger());
         open.incrementAndGet();
         synchronized (this) {
            if (this.pupils == null) {
               this.pupils = new Thread[Math.max(1, Math.min(helpers, Runtime.getRuntime().availableProcessors() / 4))];

               for (int i = 0; i < this.pupils.length; i++) {
                  Thread t = this.pupils[i] = new Thread(this::study, "farland-looks-" + i);
                  t.setDaemon(true);
                  t.start();
               }
            }
         }

         Land.Lesson lesson = new Land.Lesson(biome, cx, cz, () -> {
            try (LandTiles tiles = new LandTiles(this)) {
               tiles.learn(biome, cx, cz);
            } finally {
               open.decrementAndGet();
            }
         });
         synchronized (this.lessons) {
            this.lessons.add(lesson);
            this.lessons.notify();
         }
      }
   }

   private record Lesson(Holder<Biome> biome, int cx, int cz, Runnable what) {
   }

   /** Where the player is: what is near there is learned first. */
   public volatile double eyeX;
   public volatile double eyeZ;

   /** Waits for the next lesson: biomes of which nothing is known first, then those of which little is, and of these the nearest. */
   private Runnable next() throws InterruptedException {
      synchronized (this.lessons) {
         while (this.lessons.isEmpty()) {
            this.lessons.wait();
         }

         int best = 0;
         double least = Double.MAX_VALUE;

         for (int i = 0; i < this.lessons.size(); i++) {
            Land.Lesson l = this.lessons.get(i);
            double far = Math.hypot(l.cx * 16.0 - this.eyeX, l.cz * 16.0 - this.eyeZ) + 1.0E8 * LandTiles.looked(this, l.biome);
            if (far < least) {
               least = far;
               best = i;
            }
         }

         Land.Lesson l = this.lessons.get(best);
         this.lessons.set(best, this.lessons.get(this.lessons.size() - 1));
         this.lessons.remove(this.lessons.size() - 1);
         return l.what;
      }
   }

   private void study() {
      while (!this.closed) {
         try {
            this.next().run();
         } catch (InterruptedException var2) {
            return;
         } catch (Over e) {
            return;
         } catch (LinkageError | RuntimeException var3) {
            if (this.over()) {
               return;
            }

            Farland.LOG.warn("[farland] a biome's look could not be learned", var3);
         }
      }
   }

   /** The world is being left: its generator answers no more, and nothing begun with it can be finished. */
   public boolean over() {
      return this.closed || !this.level.getServer().isRunning();
   }

   void go() {
      if (this.over()) {
         throw new Over();
      }
   }

   public static final class Over extends RuntimeException {
      Over() {
         super("the world is being left", null, false, false);
      }
   }

   public void close() {
      if (!this.closed) {
         LandTiles.save(this);
      }

      this.closed = true;
      Bare.on = false;
      Bare.clear();
      FarGround.forget();
      synchronized (this) {
         if (this.pupils != null) {
            for (Thread t : this.pupils) {
               t.interrupt();
            }
         }
      }
   }

   /** How steep the generator holds each column of a chunk to be, in hundredths. */
   byte[] steep(int cx, int cz) {
      byte[] steep = new byte[256];
      Cell[] cells = this.generator.generatorContext().orElseThrow().filteredChunkCache.getFilteredChunk(cx, cz);

      for (int c = 0; c < 256; c++) {
         steep[c] = (byte)Math.min(255.0F, cells[c].gradient * 100.0F);
      }

      return steep;
   }

   /** From here on, in hundredths, the ground is rock. */
   int cliff() {
      return this.cliff;
   }

   private String packs;

   /**
    * What the datapacks make of the world's features and biomes, as a number: with another pack trees grow another way, and land drawn
    * with the old one is to be drawn again. Of packs that are files their content counts, of mods which of them has the last word.
    */
   public synchronized String packs() {
      if (this.packs == null) {
         java.util.zip.CRC32 sum = new java.util.zip.CRC32();
         var files = this.level.getServer().getResourceManager();

         for (String kind : new String[]{"worldgen/configured_feature", "worldgen/placed_feature", "worldgen/biome", "structure"}) {
            // (sorted by name)
            new java.util.TreeMap<>(files.listResources(kind, id -> true)).forEach((id, file) -> {
               String from = file.sourcePackId();
               sum.update((id + " " + from + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
               if (from.startsWith("file/")) {
                  try (var in = file.open()) {
                     sum.update(in.readAllBytes());
                  } catch (java.io.IOException e) {
                     Farland.LOG.warn("[farland] {} could not be read", id);
                  }
               }
            });
         }

         this.packs = Long.toHexString(sum.getValue());
      }

      return this.packs;
   }

   /** Whether lava rock may be piled up here around a volcano's crater. */
   boolean crater(int cx, int cz) {
      try {
         return Craters.near(this.generator.generatorContext().orElse(null), (cx << 4) + 8, (cz << 4) + 8);
      } catch (LinkageError e) {
         // an older FreeTerraForged, without such volcanoes
         return false;
      }
   }

   private static final class Craters {
      static boolean near(etcodehome.freeterraforged.world.worldgen.GeneratorContext ctx, int x, int z) {
         var all = ctx == null ? null : ctx.heightmap.metaRegions();
         if (all == null || all.isEmpty()) {
            return false;
         }

         for (var v : all.collectInstancesInBounds(x - 328, z - 328, x + 328, z + 328)) {
            if (v.payload instanceof etcodehome.freeterraforged.world.worldgen.cell.terrain.meta.StratovolcanoFeature.StratovolcanoSpec s && s.activeCrater) {
               float reach = s.coneRadius * s.craterRimU * 1.42F * 1.95F + 48.0F;
               if (Math.hypot(v.centerX - x, v.centerZ - z) < reach) {
                  return true;
               }
            }
         }

         return false;
      }
   }

   Cut cut(int cx, int cz) {
      return this.openCaves ? this.caves.at(cx, cz) : null;
   }

   boolean open(boolean exact) {
      if (!Bare.on && !this.closed) {
         Bare.on = true;
      }

      boolean is = FarGround.open(this.level, this.generator, this.random, exact);
      FarGround.shape(exact ? this.builds : null);
      return is;
   }

   public int ground(int x, int z) {
      return Math.max(this.level.getSeaLevel(), this.generator.getBaseHeight(x, z, Types.OCEAN_FLOOR_WG, this.level, this.random));
   }

   Holder<Biome> biome(int qx, int qy, int qz) {
      Holder<Biome> b = FarGround.keptBiome(qx, qy, qz);
      if (b == null) {
         b = this.generator.getBiomeSource().getNoiseBiome(qx, qy, qz, this.random.sampler());
         FarGround.keepBiome(qx, qy, qz, b);
      }

      return b;
   }
}
