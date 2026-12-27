package farland;

import java.util.IdentityHashMap;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import stilllife.ftfbridge.Blur;
import stilllife.ftfbridge.FarGround;
import stilllife.ftfbridge.FarGround.Ground;

final class Field extends WorldGenRegion implements Afar {
   private final Land land;
   final int cx;
   final int cz;
   final Plot[] plots = new Plot[9];
   Set<Holder<Biome>> biomes;
   private final Ground[] ground = new Ground[2304];
   private static final ThreadLocal<Field.Rough> ROUGH = ThreadLocal.withInitial(Field.Rough::new);
   final IdentityHashMap<Marked, Marked.Found> found = new IdentityHashMap<>();
   private int floor = Integer.MIN_VALUE;
   private int warm;
   boolean building;
   int big;
   int all;
   int highest;
   private final Blur blur = new Blur(this);

   Field(Land land, int cx, int cz) {
      this(land, new Plot(land, cx, cz));
   }

   private Field(Land land, Plot center) {
      super(land.level, null, ChunkPyramid.GENERATION_PYRAMID.getStepTo(ChunkStatus.FEATURES), center);
      this.land = land;
      this.cx = center.getPos().x;
      this.cz = center.getPos().z;
      this.plots[4] = center;
   }

   int grown(int kind) {
      int n = 0;

      for (Plot p : this.plots) {
         if (p != null) {
            n += kind == 1 ? p.wood : p.leaves;
         }
      }

      return n;
   }

   @Override
   public boolean warm() {
      if (this.warm == 0) {
         boolean is = this.biomes != null && Warm.under(this.cx, this.cz, 300.0F);
         if (is) {
            int y = Integer.MIN_VALUE;

            for (int i = 0; i < 9; i++) {
               y = Math.max(y, land((this.cx << 4) + i % 3 * 8, (this.cz << 4) + i / 3 * 8).y());
            }

            float less = (float)Math.max(0, y + 100 - 72) * 0.00125F;

            for (Holder<Biome> b : this.biomes) {
               is &= ((Biome)b.value()).getBaseTemperature() - less > 0.3F;
            }
         }

         this.warm = is ? 1 : 2;
      }

      return this.warm == 1;
   }

   @Override
   public int floor() {
      if (!Woods.fast) {
         return this.land.minY;
      } else {
         if (this.floor == Integer.MIN_VALUE) {
            int y = Integer.MAX_VALUE;

            for (int z = -1; z <= 16; z++) {
               for (int x = -1; x <= 16; x++) {
                  y = Math.min(y, land((this.cx << 4) + x, (this.cz << 4) + z).y());
               }
            }

            this.floor = Math.max(this.land.minY, y - 15);
         }

         return this.floor;
      }
   }

   static Ground land(int x, int z) {
      Ground g = FarGround.at(x, z);
      if (g != null) {
         return g;
      } else {
         Field.Rough r = ROUGH.get();
         x = x & -4 | 2;
         z = z & -4 | 2;
         long key = ChunkPos.asLong(x, z);
         int slot = (z >> 2 & 31) << 5 | x >> 2 & 31;
         if (r.ground[slot] == null || r.keys[slot] != key) {
            r.ground[slot] = FarGround.coarse(x, z);
            r.keys[slot] = key;
         }

         return r.ground[slot];
      }
   }

   Plot plot(int x, int z) {
      int i = x - this.cx + 1;
      int j = z - this.cz + 1;
      if (i >= 0 && j >= 0 && i <= 2 && j <= 2) {
         Plot p = this.plots[j * 3 + i];
         if (p == null) {
            this.plots[j * 3 + i] = p = new Plot(this.land, x, z);
         }

         return p;
      } else {
         return null;
      }
   }

   private BlockState at(int x, int y, int z) {
      int i = (x >> 4) - this.cx + 1;
      int j = (z >> 4) - this.cz + 1;
      if (i >= 0 && j >= 0 && i <= 2 && j <= 2) {
         Plot p = this.plots[j * 3 + i];
         if (p != null) {
            return p.at(x, y, z);
         } else {
            int at = (j << 4 | z & 15) * 48 + (i << 4 | x & 15);
            Ground g = this.ground[at];
            if (g == null) {
               this.ground[at] = g = land(x, z);
            }

            return Plot.bare(g, y);
         }
      } else {
         return Plot.bare(land(x, z), y);
      }
   }

   public ChunkAccess getChunk(int x, int z) {
      Plot p = this.plot(x, z);
      return p != null ? p : new Plot(this.land, x, z);
   }

   public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean must) {
      return this.getChunk(x, z);
   }

   public boolean hasChunk(int x, int z) {
      return Math.abs(x - this.cx) <= 8 && Math.abs(z - this.cz) <= 8;
   }

   public BlockState getBlockState(BlockPos p) {
      return this.at(p.getX(), p.getY(), p.getZ());
   }

   public FluidState getFluidState(BlockPos p) {
      return this.getBlockState(p).getFluidState();
   }

   public BlockEntity getBlockEntity(BlockPos p) {
      return null;
   }

   public boolean ensureCanWrite(BlockPos p) {
      return Math.abs((p.getX() >> 4) - this.cx) <= 1 && Math.abs((p.getZ() >> 4) - this.cz) <= 1;
   }

   public boolean setBlock(BlockPos p, BlockState s, int flags, int left) {
      if (!this.building) {
         if (this.ensureCanWrite(p) && !this.isOutsideBuildHeight(p)) {
            this.all++;
            this.highest = Math.max(this.highest, p.getY());
            if (Woods.big(s)) {
               this.big++;
            }

            this.plot(p.getX() >> 4, p.getZ() >> 4).put(Plot.key(p.getX(), p.getY(), p.getZ()), s);
            return true;
         } else {
            return false;
         }
      } else {
         return !this.isOutsideBuildHeight(p) && super.setBlock(p, s, flags, left);
      }
   }

   public boolean destroyBlock(BlockPos p, boolean drop, Entity by, int left) {
      return !this.getBlockState(p).isAir() && this.setBlock(p, Blocks.AIR.defaultBlockState(), 3, left);
   }

   public boolean addFreshEntity(Entity e) {
      return false;
   }

   public Player getNearestPlayer(double x, double y, double z, double r, Predicate<Entity> test) {
      return null;
   }

   public boolean isStateAtPosition(BlockPos p, Predicate<BlockState> test) {
      return test.test(this.getBlockState(p));
   }

   public boolean isFluidAtPosition(BlockPos p, Predicate<FluidState> test) {
      return test.test(this.getFluidState(p));
   }

   public int getHeight(Types type, int x, int z) {
      return this.getChunk(x >> 4, z >> 4).getHeight(type, x & 15, z & 15) + 1;
   }

   public Holder<Biome> getBiome(BlockPos p) {
      return this.blur.at(p);
   }

   public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
      int low = this.land.minY >> 2;
      return this.land.biome(qx, Math.max(low, Math.min(low + (this.land.height >> 2) - 1, qy)), qz);
   }

   public Holder<Biome> getUncachedNoiseBiome(int qx, int qy, int qz) {
      return this.getNoiseBiome(qx, qy, qz);
   }

   public int getBrightness(LightLayer layer, BlockPos p) {
      return layer == LightLayer.SKY && this.canSeeSky(p) ? 15 : 0;
   }

   public int getRawBrightness(BlockPos p, int less) {
      return Math.max(0, this.getBrightness(LightLayer.SKY, p) - less);
   }

   public boolean canSeeSky(BlockPos p) {
      return p.getY() >= this.getHeight(Types.MOTION_BLOCKING, p.getX(), p.getZ());
   }

   public LevelTickAccess<Block> getBlockTicks() {
      return BlackholeTickAccess.emptyLevelList();
   }

   public LevelTickAccess<Fluid> getFluidTicks() {
      return BlackholeTickAccess.emptyLevelList();
   }

   static SectionPos origin(Land land, int cx, int cz) {
      return SectionPos.of(new ChunkPos(cx, cz), land.level.getMinSection());
   }

   private static final class Rough {
      final long[] keys = new long[1024];
      final Ground[] ground = new Ground[1024];
   }
}
