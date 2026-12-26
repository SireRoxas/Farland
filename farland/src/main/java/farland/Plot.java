package farland;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.TickContainerAccess;
import stilllife.ftfbridge.FarGround;

/** A chunk that is only its ground and what grows on it. */
final class Plot extends ProtoChunk {
   private static final BlockState AIR = Blocks.AIR.defaultBlockState();
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   private static final BlockState WATER = Blocks.WATER.defaultBlockState();
   private final Land land;
   private final int x0;
   private final int z0;
   /** What stands here besides the bare ground, by {@link #key}. */
   final Int2ObjectOpenHashMap<BlockState> built = new Int2ObjectOpenHashMap<>();
   private final int[] high = new int[256];
   private final FarGround.Ground[] ground = new FarGround.Ground[256];

   Plot(Land land, int cx, int cz) {
      super(new ChunkPos(cx, cz), UpgradeData.EMPTY, land.level, land.biomes, null);
      this.land = land;
      this.x0 = cx << 4;
      this.z0 = cz << 4;
      java.util.Arrays.fill(this.high, Integer.MIN_VALUE);
   }

   static int key(int x, int y, int z) {
      return y << 8 | (z & 15) << 4 | x & 15;
   }

   void put(int key, BlockState s) {
      this.built.put(key, s);
      int c = key & 255;
      int y = key >> 8;
      if (y > this.high[c]) {
         this.high[c] = y;
      }
   }

   static BlockState bare(FarGround.Ground g, int y) {
      if (y > g.top()) {
         return AIR;
      }

      int d = g.y() - y;
      return d < 0 ? WATER : d < g.under().length ? g.under()[d] : STONE;
   }

   BlockState at(int x, int y, int z) {
      int c = (z & 15) << 4 | x & 15;
      if (y <= this.high[c]) {
         BlockState s = this.built.get(y << 8 | c);
         if (s != null) {
            return s;
         }
      }

      return bare(this.ground(c), y);
   }

   private FarGround.Ground ground(int c) {
      FarGround.Ground g = this.ground[c];
      if (g == null) {
         this.ground[c] = g = Field.land(this.x0 + (c & 15), this.z0 + (c >> 4));
      }

      return g;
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
   public BlockState setBlockState(BlockPos p, BlockState s, boolean moved) {
      BlockState old = this.getBlockState(p);
      this.put(key(p.getX(), p.getY(), p.getZ()), s);
      return old;
   }

   @Override
   public BlockEntity getBlockEntity(BlockPos p) {
      return null;
   }

   @Override
   public void setBlockEntity(BlockEntity e) {
   }

   @Override
   public int getHeight(Heightmap.Types type, int x, int z) {
      FarGround.Ground g = this.ground((z & 15) << 4 | x & 15);
      int base = type.isOpaque().test(WATER) ? g.top() : g.y();
      int high = this.high[(z & 15) << 4 | x & 15];
      if (high < base && this.built.isEmpty() || type == Heightmap.Types.WORLD_SURFACE_WG || type == Heightmap.Types.OCEAN_FLOOR_WG) {
         return base;
      }

      int y = Math.max(high, g.top());
      int low = g.y() - 24;
      while (y > low && !type.isOpaque().test(this.at(x, y, z))) {
         y--;
      }

      return y;
   }

   @Override
   public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
      return this.land.biome(qx, qy, qz);
   }

   @Override
   public ChunkStatus getPersistedStatus() {
      return ChunkStatus.CARVERS;
   }

   @Override
   public TickContainerAccess<Block> getBlockTicks() {
      return BlackholeTickAccess.emptyContainer();
   }

   @Override
   public TickContainerAccess<Fluid> getFluidTicks() {
      return BlackholeTickAccess.emptyContainer();
   }
}
