package stilllife.ftfbridge;

import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.cell.terrain.meta.MetaRegionInstance;
import etcodehome.freeterraforged.world.worldgen.cell.terrain.meta.MetaRegionLayer;
import etcodehome.freeterraforged.world.worldgen.cell.terrain.meta.StratovolcanoFeature;
import etcodehome.freeterraforged.world.worldgen.surface.VolcanoCalderaBuilder;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * The lava lakes of FreeTerraForged's volcanoes (since 1.0.0061): it digs and fills them chunk by chunk before the surface
 * rules, not in its heights, so far land had a green hollow there. Its own step runs here, on a chunk of bare heights.
 */
final class FarCrater {
   private static final BlockState AIR = Blocks.AIR.defaultBlockState();
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   /** Older versions have no such volcanoes. */
   static final boolean HERE = here();

   private static boolean here() {
      try {
         Class.forName("etcodehome.freeterraforged.world.worldgen.surface.VolcanoCalderaBuilder", false, FarCrater.class.getClassLoader());
         return true;
      } catch (ClassNotFoundException | LinkageError e) {
         return false;
      }
   }

   interface Heights {
      int at(int x, int z);
   }

   private record Kept(Object of, long key, Pit pit) {
   }

   private static final AtomicReferenceArray<Kept> NEAR = new AtomicReferenceArray<>(1 << 9);
   private static final AtomicReferenceArray<Kept> FAR = new AtomicReferenceArray<>(1 << 9);

   private FarCrater() {
   }

   /** What stands in this chunk because of a crater; null: none near. */
   static Pit at(ServerLevel level, Registry<Biome> biomes, GeneratorContext ctx, int cx, int cz, boolean near, Heights heights) {
      return HERE && ctx != null && Look.close(ctx, cx, cz) ? kept(level, biomes, ctx, cx, cz, near ? NEAR : FAR, heights) : null;
   }

   private static Pit kept(ServerLevel level, Registry<Biome> biomes, GeneratorContext ctx, int cx, int cz, AtomicReferenceArray<Kept> all, Heights heights) {
      long key = ChunkPos.asLong(cx, cz);
      int slot = (int)HashCommon.mix(key) & all.length() - 1;
      Kept k = all.get(slot);
      if (k == null || k.key != key || k.of != ctx) {
         Pit pit = new Pit(level, biomes, cx, cz, heights);
         Look.dig(pit, ctx);
         k = new Kept(ctx, key, pit.changed ? pit : null);
         all.set(slot, k);
      }

      return k.pit;
   }

   /** All that names the new classes: never loaded with an older version. */
   private static final class Look {
      static boolean close(GeneratorContext ctx, int cx, int cz) {
         MetaRegionLayer all = ctx.heightmap.metaRegions();
         int x = (cx << 4) + 8;
         int z = (cz << 4) + 8;
         if (all == null || !all.hasInfluence(x, z)) {
            return false;
         }

         for (MetaRegionInstance v : all.collectInstancesInBounds(x - 8, z - 8, x + 8, z + 8)) {
            if (v.payload instanceof StratovolcanoFeature.StratovolcanoSpec s && s.activeCrater) {
               float reach = s.coneRadius * s.craterRimU * 1.42F * 1.95F + 48.0F;
               if ((v.centerX - x) * (v.centerX - x) + (v.centerZ - z) * (v.centerZ - z) < reach * reach) {
                  return true;
               }
            }
         }

         return false;
      }

      static void dig(Pit pit, GeneratorContext ctx) {
         VolcanoCalderaBuilder.apply(pit, ctx);
      }
   }

   static final class Pit extends ProtoChunk {
      private final Int2ObjectOpenHashMap<BlockState> blocks = new Int2ObjectOpenHashMap<>();
      private final int[] base = new int[256];
      private final int[] high = new int[256];
      boolean changed;

      Pit(ServerLevel level, Registry<Biome> biomes, int cx, int cz, Heights heights) {
         super(new ChunkPos(cx, cz), UpgradeData.EMPTY, level, biomes, null);
         for (int i = 0; i < 256; i++) {
            this.base[i] = this.high[i] = heights.at((cx << 4) + (i & 15), (cz << 4) + (i >> 4));
         }
      }

      /** The highest block of a column, lava too. */
      int high(int i) {
         return this.high[i];
      }

      /** What the crater put there, or null. */
      BlockState put(int i, int y) {
         return this.blocks.get(y << 8 | i);
      }

      @Override
      public BlockState getBlockState(BlockPos p) {
         int i = (p.getZ() & 15) << 4 | p.getX() & 15;
         BlockState s = this.blocks.get(p.getY() << 8 | i);
         return s != null ? s : p.getY() > this.base[i] ? AIR : STONE;
      }

      @Override
      public net.minecraft.world.level.material.FluidState getFluidState(BlockPos p) {
         return this.getBlockState(p).getFluidState();
      }

      @Override
      public BlockState setBlockState(BlockPos p, BlockState s, boolean moved) {
         int i = (p.getZ() & 15) << 4 | p.getX() & 15;
         int y = p.getY();
         if (y < this.base[i] - 64) {
            // the vent deep under it
            return STONE;
         }

         this.changed = true;
         this.blocks.put(y << 8 | i, s);
         if (y > this.high[i] && !s.isAir()) {
            this.high[i] = y;
         } else if (y == this.high[i] && s.isAir()) {
            int h = y - 1;
            while (h > this.base[i] - 64 && this.blocks.getOrDefault(h << 8 | i, h > this.base[i] ? AIR : STONE).isAir()) {
               h--;
            }

            this.high[i] = h;
         }

         return null;
      }

      @Override
      public int getHeight(Heightmap.Types type, int x, int z) {
         return this.high[(z & 15) << 4 | x & 15];
      }
   }
}
