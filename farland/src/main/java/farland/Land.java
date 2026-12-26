package farland;

import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.levelgen.RandomState;
import org.jetbrains.annotations.Nullable;
import stilllife.ftfbridge.FarGround;

/** One world's land: what all drawing threads share. */
public final class Land {
   public final ServerLevel level;
   public final TerraForgedChunkGenerator generator;
   public final RandomState random;
   public final long seed;
   public final int minY;
   public final int height;
   final Registry<Biome> biomes;
   final Set<Holder<Biome>> possible;
   final List<FeatureSorter.StepFeatureData> steps;
   final Woods woods;
   final Ice ice;
   private final stilllife.ftfbridge.FarCaves caves;
   /** Whether caves that open to the surface are drawn. */
   public volatile boolean openCaves = true;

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
      this.ice = new Ice(this);
      this.caves = new stilllife.ftfbridge.FarCaves(level, generator.generatorSettings().value(), this.random);
   }

   public static @Nullable Land ofOverworld(ServerLevel level) {
      if (level == null || !Level.OVERWORLD.equals(level.dimension()) || !(level.getChunkSource().getGenerator() instanceof TerraForgedChunkGenerator g)
         || g.plan().isEmpty() || g.generatorContext().isEmpty()) {
         return null;
      }

      try {
         return new Land(level, g);
      } catch (ReflectiveOperationException | RuntimeException e) {
         Farland.LOG.error("[farland] This world's land could not be read", e);
         return null;
      }
   }

   private final java.util.concurrent.LinkedBlockingQueue<Runnable> lessons = new java.util.concurrent.LinkedBlockingQueue<>();
   private final Set<Holder<Biome>> asked = java.util.concurrent.ConcurrentHashMap.newKeySet();
   private volatile Thread[] pupils;
   private volatile boolean closed;

   /** Grows one real chunk of this biome, on a thread of its own, for the tiles too far out to grow theirs. */
   void learn(Holder<Biome> biome, int cx, int cz) {
      if (this.closed || !this.asked.add(biome)) {
         return;
      }

      synchronized (this) {
         if (this.pupils == null) {
            this.pupils = new Thread[Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 4))];
            for (int i = 0; i < this.pupils.length; i++) {
               Thread t = this.pupils[i] = new Thread(this::study, "farland-looks-" + i);
               t.setDaemon(true);
               t.start();
            }
         }
      }

      this.lessons.add(() -> {
         try (LandTiles tiles = new LandTiles(this)) {
            tiles.learn(biome, cx, cz);
         }
      });
   }

   private void study() {
      while (!this.closed) {
         try {
            this.lessons.take().run();
         } catch (InterruptedException e) {
            return;
         } catch (RuntimeException | LinkageError e) {
            Farland.LOG.warn("[farland] a biome's look could not be learned", e);
         }
      }
   }

   public void close() {
      if (!this.closed) {
         LandTiles.save(this);
      }

      this.closed = true;
      synchronized (this) {
         if (this.pupils != null) {
            for (Thread t : this.pupils) {
               t.interrupt();
            }
         }
      }
   }

   stilllife.ftfbridge.FarCaves.Cut cut(int cx, int cz) {
      return this.openCaves ? this.caves.at(cx, cz) : null;
   }

   boolean open(boolean exact) {
      return FarGround.open(this.level, this.generator, this.random, exact);
   }

   /** The height of the ground, quickly: near enough to tell where a look ends. */
   public int ground(int x, int z) {
      return Math.max(this.level.getSeaLevel(), this.generator.getBaseHeight(x, z, net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG, this.level, this.random));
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
