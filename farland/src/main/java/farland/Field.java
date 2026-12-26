package farland;

import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.LevelTickAccess;
import stilllife.ftfbridge.FarGround;

/** The land around one chunk while things grow on it: the chunk and the eight around it can be built on, as in the game. */
final class Field extends WorldGenRegion implements Afar {
   private final Land land;
   final int cx;
   final int cz;
   final Plot[] plots = new Plot[9];
   /** What may grow here; asked for at every step. */
   java.util.Set<Holder<Biome>> biomes;
   private final FarGround.Ground[] ground = new FarGround.Ground[48 * 48];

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

   private static final class Rough {
      final long[] keys = new long[1024];
      final FarGround.Ground[] ground = new FarGround.Ground[1024];
   }

   private static final ThreadLocal<Rough> ROUGH = ThreadLocal.withInitial(Rough::new);

   /** The ground as the game makes it; on a thread that draws from afar one for eight blocks each way does (icebergs float). */
   static FarGround.Ground land(int x, int z) {
      FarGround.Ground g = FarGround.at(x, z);
      if (g != null) {
         return g;
      }

      Rough r = ROUGH.get();
      x = x & -8 | 4;
      z = z & -8 | 4;
      long key = net.minecraft.world.level.ChunkPos.asLong(x, z);
      int slot = (z >> 3 & 31) << 5 | x >> 3 & 31;
      if (r.ground[slot] == null || r.keys[slot] != key) {
         r.ground[slot] = FarGround.coarse(x, z);
         r.keys[slot] = key;
      }

      return r.ground[slot];
   }

   /** One of the nine, or null. */
   Plot plot(int x, int z) {
      int i = x - this.cx + 1;
      int j = z - this.cz + 1;
      if (i < 0 || j < 0 || i > 2 || j > 2) {
         return null;
      }

      Plot p = this.plots[j * 3 + i];
      if (p == null) {
         this.plots[j * 3 + i] = p = new Plot(this.land, x, z);
      }

      return p;
   }

   private BlockState at(int x, int y, int z) {
      int i = (x >> 4) - this.cx + 1;
      int j = (z >> 4) - this.cz + 1;
      if (i < 0 || j < 0 || i > 2 || j > 2) {
         return Plot.bare(land(x, z), y);
      }

      Plot p = this.plots[j * 3 + i];
      if (p != null) {
         return p.at(x, y, z);
      }

      int at = (j << 4 | z & 15) * 48 + (i << 4 | x & 15);
      FarGround.Ground g = this.ground[at];
      if (g == null) {
         this.ground[at] = g = land(x, z);
      }

      return Plot.bare(g, y);
   }

   @Override
   public ChunkAccess getChunk(int x, int z) {
      Plot p = this.plot(x, z);
      return p != null ? p : new Plot(this.land, x, z);
   }

   @Override
   public ChunkAccess getChunk(int x, int z, ChunkStatus status, boolean must) {
      return this.getChunk(x, z);
   }

   @Override
   public boolean hasChunk(int x, int z) {
      return Math.abs(x - this.cx) <= 8 && Math.abs(z - this.cz) <= 8;
   }

   @Override
   public BlockState getBlockState(BlockPos p) {
      return this.at(p.getX(), p.getY(), p.getZ());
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
      return Math.abs((p.getX() >> 4) - this.cx) <= 1 && Math.abs((p.getZ() >> 4) - this.cz) <= 1;
   }

   @Override
   public boolean setBlock(BlockPos p, BlockState s, int flags, int left) {
      if (!this.ensureCanWrite(p) || this.isOutsideBuildHeight(p)) {
         return false;
      }

      this.plot(p.getX() >> 4, p.getZ() >> 4).put(Plot.key(p.getX(), p.getY(), p.getZ()), s);
      return true;
   }

   @Override
   public boolean destroyBlock(BlockPos p, boolean drop, Entity by, int left) {
      return !this.getBlockState(p).isAir() && this.setBlock(p, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 3, left);
   }

   @Override
   public boolean addFreshEntity(Entity e) {
      return false;
   }

   @Override
   public Player getNearestPlayer(double x, double y, double z, double r, Predicate<Entity> test) {
      return null;
   }

   @Override
   public boolean isStateAtPosition(BlockPos p, Predicate<BlockState> test) {
      return test.test(this.getBlockState(p));
   }

   @Override
   public boolean isFluidAtPosition(BlockPos p, Predicate<FluidState> test) {
      return test.test(this.getFluidState(p));
   }

   @Override
   public int getHeight(Heightmap.Types type, int x, int z) {
      return this.getChunk(x >> 4, z >> 4).getHeight(type, x & 15, z & 15) + 1;
   }

   private final stilllife.ftfbridge.Blur blur = new stilllife.ftfbridge.Blur(this);

   @Override
   public Holder<Biome> getBiome(BlockPos p) {
      return this.blur.at(p);
   }

   @Override
   public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
      // as chunks do: their lowest and highest biomes go on for ever
      int low = this.land.minY >> 2;
      return this.land.biome(qx, Math.max(low, Math.min(low + (this.land.height >> 2) - 1, qy)), qz);
   }

   @Override
   public Holder<Biome> getUncachedNoiseBiome(int qx, int qy, int qz) {
      return this.getNoiseBiome(qx, qy, qz);
   }

   /** Lamps do not matter to what grows; the real light engine must not be asked from here. */
   @Override
   public int getBrightness(LightLayer layer, BlockPos p) {
      return layer == LightLayer.SKY && this.canSeeSky(p) ? 15 : 0;
   }

   @Override
   public int getRawBrightness(BlockPos p, int less) {
      return Math.max(0, this.getBrightness(LightLayer.SKY, p) - less);
   }

   @Override
   public boolean canSeeSky(BlockPos p) {
      return p.getY() >= this.getHeight(Heightmap.Types.MOTION_BLOCKING, p.getX(), p.getZ());
   }

   @Override
   public LevelTickAccess<Block> getBlockTicks() {
      return BlackholeTickAccess.emptyLevelList();
   }

   @Override
   public LevelTickAccess<Fluid> getFluidTicks() {
      return BlackholeTickAccess.emptyLevelList();
   }

   static SectionPos origin(Land land, int cx, int cz) {
      return SectionPos.of(new net.minecraft.world.level.ChunkPos(cx, cz), land.level.getMinSection());
   }
}
