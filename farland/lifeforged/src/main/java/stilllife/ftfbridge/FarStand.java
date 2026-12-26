package stilllife.ftfbridge;

import etcodehome.freeterraforged.world.worldgen.feature.ScreeFeature;
import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.material.FluidState;

/**
 * A chunk's bare ground as the game makes it, without making the chunk: FreeTerraForged's erosion pass, with all Lifeforged
 * hangs on it (rock, scree, soil, shores, mountain snow), runs here for real, on a chunk that holds nothing but the top of
 * its columns. Plants are rolled from the ground up: one wrong block under one tree, and all trees after it stand elsewhere.
 */
final class FarStand extends WorldGenRegion {
   /** Blocks of a column that are held: some over the ground, the rest under it. */
   static final int OVER = 6;
   static final int HELD = 58;
   private static final BlockState AIR = Blocks.AIR.defaultBlockState();
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   private static final BlockState WATER = Blocks.WATER.defaultBlockState();

   interface Land {
      int solid(int x, int z);

      int top(int x, int z);

      Holder<Biome> biome(int qx, int qy, int qz);
   }

   private final Land land;
   private final Stand center;
   private final Stand[] around = new Stand[25];
   private final int cx;
   private final int cz;
   private final Registry<Biome> biomes;

   FarStand(ServerLevel level, Registry<Biome> biomes, Land land, int cx, int cz) {
      this(level, biomes, land, new Stand(level, biomes, land, cx, cz));
   }

   private FarStand(ServerLevel level, Registry<Biome> biomes, Land land, Stand center) {
      super(level, null, ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.SURFACE), center);
      this.land = land;
      this.biomes = biomes;
      this.center = center;
      this.cx = center.getPos().x;
      this.cz = center.getPos().z;
      center.hold();
   }

   final Blur blur = new Blur(this);

   @Override
   public Holder<Biome> getBiome(BlockPos p) {
      return this.blur.at(p);
   }

   Stand center() {
      return this.center;
   }

   void erode(TerraForgedChunkGenerator gen, List<ConfiguredFeature<?, ?>> passes) {
      for (ConfiguredFeature<?, ?> f : passes) {
         f.place(this, gen, RandomSource.create(0L), new BlockPos(this.cx << 4, this.getMinBuildHeight(), this.cz << 4));
      }
   }

   static List<ConfiguredFeature<?, ?>> passes(ServerLevel level) {
      return level.registryAccess().registryOrThrow(net.minecraft.core.registries.Registries.CONFIGURED_FEATURE).stream()
         .filter(f -> f.config() instanceof ScreeFeature.Config && f.feature() instanceof ScreeFeature).limit(1L).toList();
   }

   int bed(int x, int z) {
      Stand s = this.stand(x >> 4, z >> 4);
      int i = (z & 15) << 4 | x & 15;
      int y = s.solid(i) + OVER;
      if (s.top(i) <= y || y - HELD <= this.getMinBuildHeight()) {
         return Integer.MIN_VALUE;
      }

      BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
      for (int low = y - HELD; y > low; y--) {
         if (FtfTerrain.isTerrain(s.getBlockState(p.set(x, y, z)), this, p)) {
            return y;
         }
      }

      return Integer.MIN_VALUE;
   }

   private Stand stand(int x, int z) {
      if (x == this.cx && z == this.cz) {
         return this.center;
      }

      int i = x - this.cx + 2;
      int j = z - this.cz + 2;
      if (i < 0 || j < 0 || i > 4 || j > 4) {
         return new Stand(this.getLevel(), this.biomes, this.land, x, z);
      }

      Stand s = this.around[j * 5 + i];
      if (s == null) {
         this.around[j * 5 + i] = s = new Stand(this.getLevel(), this.biomes, this.land, x, z);
      }

      return s;
   }

   @Override
   public ChunkAccess getChunk(int x, int z) {
      return this.stand(x, z);
   }

   @Override
   public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean must) {
      return this.stand(x, z);
   }

   @Override
   public boolean hasChunk(int x, int z) {
      return true;
   }

   @Override
   public BlockState getBlockState(BlockPos p) {
      return this.stand(p.getX() >> 4, p.getZ() >> 4).getBlockState(p);
   }

   @Override
   public FluidState getFluidState(BlockPos p) {
      return this.getBlockState(p).getFluidState();
   }

   @Override
   public BlockEntity getBlockEntity(BlockPos p) {
      return null;
   }

   @Override
   public boolean ensureCanWrite(BlockPos p) {
      return true;
   }

   @Override
   public boolean setBlock(BlockPos p, BlockState s, int flags, int left) {
      this.stand(p.getX() >> 4, p.getZ() >> 4).setBlockState(p, s, false);
      return true;
   }

   @Override
   public boolean isStateAtPosition(BlockPos p, Predicate<BlockState> test) {
      return test.test(this.getBlockState(p));
   }

   @Override
   public int getHeight(Heightmap.Types type, int x, int z) {
      return this.stand(x >> 4, z >> 4).getHeight(type, x & 15, z & 15) + 1;
   }

   @Override
   public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
      return this.land.biome(qx, qy, qz);
   }

   @Override
   public Holder<Biome> getUncachedNoiseBiome(int qx, int qy, int qz) {
      return this.land.biome(qx, qy, qz);
   }

   static final class Stand extends ProtoChunk {
      private final Land land;
      private final int[] solid = new int[256];
      private final int[] top = new int[256];
      private BlockState[][] held;

      Stand(ServerLevel level, Registry<Biome> biomes, Land land, int cx, int cz) {
         super(new ChunkPos(cx, cz), UpgradeData.EMPTY, level, biomes, null);
         this.land = land;
         java.util.Arrays.fill(this.solid, Integer.MIN_VALUE);
      }

      private void know(int i) {
         if (this.solid[i] == Integer.MIN_VALUE) {
            int x = this.getPos().getMinBlockX() + (i & 15);
            int z = this.getPos().getMinBlockZ() + (i >> 4);
            this.top[i] = this.land.top(x, z);
            this.solid[i] = this.land.solid(x, z);
         }
      }

      int solid(int i) {
         this.know(i);
         return this.solid[i];
      }

      int top(int i) {
         this.know(i);
         return this.top[i];
      }

      void hold() {
         this.held = new BlockState[256][];
         for (int i = 0; i < 256; i++) {
            this.know(i);
            BlockState[] c = new BlockState[HELD];
            for (int k = 0; k < HELD; k++) {
               c[k] = this.bare(i, this.solid[i] + OVER - k);
            }

            this.held[i] = c;
         }
      }

      BlockState[] held(int i) {
         return this.held[i];
      }

      private BlockState bare(int i, int y) {
         return y > this.top[i] ? AIR : y > this.solid[i] ? WATER : STONE;
      }

      @Override
      public BlockState getBlockState(BlockPos p) {
         int i = (p.getZ() & 15) << 4 | p.getX() & 15;
         this.know(i);
         if (this.held != null) {
            int k = this.solid[i] + OVER - p.getY();
            if (k >= 0 && k < HELD) {
               return this.held[i][k];
            }
         }

         return this.bare(i, p.getY());
      }

      @Override
      public FluidState getFluidState(BlockPos p) {
         return this.getBlockState(p).getFluidState();
      }

      @Override
      public BlockState setBlockState(BlockPos p, BlockState s, boolean moved) {
         int i = (p.getZ() & 15) << 4 | p.getX() & 15;
         if (this.held != null) {
            int k = this.solid[i] + OVER - p.getY();
            if (k >= 0 && k < HELD) {
               BlockState old = this.held[i][k];
               this.held[i][k] = s;
               return old;
            }
         }

         return null;
      }

      @Override
      public int getHeight(Heightmap.Types type, int x, int z) {
         int i = (z & 15) << 4 | x & 15;
         this.know(i);
         return type.isOpaque().test(WATER) ? this.top[i] : this.solid[i];
      }

      @Override
      public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
         return this.land.biome(qx, qy, qz);
      }

      @Override
      public ChunkStatus getPersistedStatus() {
         return ChunkStatus.SURFACE;
      }
   }
}
