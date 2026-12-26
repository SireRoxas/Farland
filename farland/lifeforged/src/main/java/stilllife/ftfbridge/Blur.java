package stilllife.ftfbridge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;

/**
 * The game blurs borders between biomes: for each block it throws dice for the eight nearest of its biome points. Where all
 * eight are the same biome, and nearly everywhere they are, the dice change nothing. For one thread.
 */
public final class Blur {
   private static final int KEPT = 1024;
   private final LevelReader level;
   private final BiomeManager manager;
   private final long[] keys = new long[KEPT];
   private final Object[] is = new Object[KEPT];
   private static final Object MIXED = new Object();

   public Blur(LevelReader level) {
      this.level = level;
      this.manager = level.getBiomeManager();
   }

   @SuppressWarnings("unchecked")
   public Holder<Biome> at(BlockPos p) {
      int x = p.getX() - 2 >> 2;
      int y = p.getY() - 2 >> 2;
      int z = p.getZ() - 2 >> 2;
      long key = BlockPos.asLong(x, y, z);
      int slot = (y & 15) << 6 | (z & 7) << 3 | x & 7;
      Object b = this.is[slot];
      if (b == null || this.keys[slot] != key) {
         b = this.level.getNoiseBiome(x, y, z);
         for (int i = 1; i < 8 && b != MIXED; i++) {
            if (this.level.getNoiseBiome(x + (i & 1), y + (i >> 1 & 1), z + (i >> 2)) != b) {
               b = MIXED;
            }
         }

         this.keys[slot] = key;
         this.is[slot] = b;
      }

      return b == MIXED ? this.manager.getBiome(p) : (Holder<Biome>)b;
   }
}
