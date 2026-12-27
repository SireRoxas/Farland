package farland;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.Arrays;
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
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.ticks.BlackholeTickAccess;
import net.minecraft.world.ticks.TickContainerAccess;
import stilllife.ftfbridge.FarGround.Ground;

final class Plot extends ProtoChunk {
   private static final BlockState AIR = Blocks.AIR.defaultBlockState();
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   private static final BlockState WATER = Blocks.WATER.defaultBlockState();
   private final Land land;
   private final int x0;
   private final int z0;
   final Int2ObjectOpenHashMap<BlockState> built = new Int2ObjectOpenHashMap();
   private final int[] high = new int[256];
   private final Ground[] ground = new Ground[256];
   int wood;
   int leaves;

   Plot(Land land, int cx, int cz) {
      super(new ChunkPos(cx, cz), UpgradeData.EMPTY, land.level, land.biomes, null);
      this.land = land;
      this.x0 = cx << 4;
      this.z0 = cz << 4;
      Arrays.fill(this.high, Integer.MIN_VALUE);
   }

   static int key(int x, int y, int z) {
      return y << 8 | (z & 15) << 4 | x & 15;
   }

   void put(int key, BlockState s) {
      BlockState old = (BlockState)this.built.put(key, s);
      int kind = Marked.kind(s);
      if (kind == 1) {
         this.wood++;
      } else if (kind == 2) {
         this.leaves++;
      }

      if (old != null && (kind = Marked.kind(old)) != 0) {
         if (kind == 1) {
            this.wood++;
         } else {
            this.leaves++;
         }
      }

      int c = key & 0xFF;
      int y = key >> 8;
      if (y > this.high[c]) {
         this.high[c] = y;
      }
   }

   static BlockState bare(Ground g, int y) {
      if (y > g.top()) {
         return AIR;
      } else {
         int d = g.y() - y;
         return d < 0 ? WATER : (d < g.under().length ? g.under()[d] : STONE);
      }
   }

   BlockState at(int x, int y, int z) {
      int c = (z & 15) << 4 | x & 15;
      if (y <= this.high[c]) {
         BlockState s = (BlockState)this.built.get(y << 8 | c);
         if (s != null) {
            return s;
         }
      }

      return bare(this.ground(c), y);
   }

   private Ground ground(int c) {
      Ground g = this.ground[c];
      if (g == null) {
         this.ground[c] = g = Field.land(this.x0 + (c & 15), this.z0 + (c >> 4));
      }

      return g;
   }

   public BlockState getBlockState(BlockPos p) {
      return this.at(p.getX(), p.getY(), p.getZ());
   }

   public FluidState getFluidState(BlockPos p) {
      return this.getBlockState(p).getFluidState();
   }

   public BlockState setBlockState(BlockPos p, BlockState s, boolean moved) {
      this.put(key(p.getX(), p.getY(), p.getZ()), s);
      return null;
   }

   public BlockEntity getBlockEntity(BlockPos p) {
      return null;
   }

   public void setBlockEntity(BlockEntity e) {
   }

   public int getHeight(Types type, int x, int z) {
      Ground g = this.ground((z & 15) << 4 | x & 15);
      int base = type.isOpaque().test(WATER) ? g.top() : g.y();
      int high = this.high[(z & 15) << 4 | x & 15];
      if ((high >= base || !this.built.isEmpty()) && type != Types.WORLD_SURFACE_WG && type != Types.OCEAN_FLOOR_WG) {
         int y = Math.max(high, g.top());
         int low = g.y() - 24;

         while (y > low && !type.isOpaque().test(this.at(x, y, z))) {
            y--;
         }

         return y;
      } else {
         return base;
      }
   }

   public Holder<Biome> getNoiseBiome(int qx, int qy, int qz) {
      return this.land.biome(qx, qy, qz);
   }

   public ChunkStatus getPersistedStatus() {
      return ChunkStatus.CARVERS;
   }

   public TickContainerAccess<Block> getBlockTicks() {
      return BlackholeTickAccess.emptyContainer();
   }

   public TickContainerAccess<Fluid> getFluidTicks() {
      return BlackholeTickAccess.emptyContainer();
   }
}
