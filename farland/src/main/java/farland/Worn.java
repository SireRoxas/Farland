package farland;

import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.cell.filter.FilterGrid;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.LookupScope;

/**
 * Land as it is when wind and water are done with it, for a tile that is only sketched. What the generator gives a column by itself comes
 * before the erosion: hills too smooth to be steep anywhere, so all their rock was under grass. FreeTerraForged's own filters take a grid
 * with any room between its columns, and are run over that of the tile.
 *
 * <p>After an idea of FreeTerraForged's Adventure Time (MIT).
 */
final class Worn implements FilterGrid {
   private static final int EDGE = 4;
   /** So many columns to one of the tile. With one alone a slope is what lies between places too far apart: every step in it is lost. */
   private static final int FINE = Integer.getInteger("farland.worn_fine", 2);
   private static final int SIZE = 32 * FINE + 2 * EDGE;
   /** With more blocks in a column than this there is nothing left of a gully. */
   static final int COARSEST = Integer.getInteger("farland.worn", 4);
   private final Cell[] cells = new Cell[SIZE * SIZE];
   private final Cell[] row = new Cell[SIZE];
   /** Those with a climate too. */
   private final boolean[] whole = new boolean[SIZE * SIZE];
   private final float[] xs = new float[SIZE];
   private final float[] zs = new float[SIZE];
   private int x0;
   private int z0;
   private int step;

   Worn() {
      for (int i = 0; i < this.cells.length; i++) {
         this.cells[i] = new Cell();
      }
   }

   /** Until this is closed, the middle of every column of the tile is worn land. It must be closed before anything opened earlier. */
   LookupScope over(GeneratorContext ctx, int blockX, int blockZ, int voxel) {
      int step = this.step = voxel / FINE;
      this.x0 = blockX + (voxel >> 1) - EDGE * step;
      this.z0 = blockZ + (voxel >> 1) - EDGE * step;

      for (int z = 0; z < SIZE; z++) {
         int n = 0;

         for (int x = 0; x < SIZE; x++) {
            Cell c = this.cells[z * SIZE + x];
            if (this.whole[z * SIZE + x] = made(x, z, voxel)) {
               // made already for this tile
               c.copyFrom(CellSampler.getCachedOrLookup(ctx.lookup, this.x0 + x * step, this.z0 + z * step, true));
            } else {
               this.xs[n] = this.x0 + x * step;
               this.zs[n] = this.z0 + z * step;
               this.row[n++] = c.reset();
            }
         }

         if (n > 0) {
            // the wearing asks for nothing of the climate
            ctx.heightmap.applyBatch(this.row, this.xs, this.zs, n, true, false);
         }
      }

      if (ctx.filters != null) {
         ctx.filters.apply(this);
         // the farther apart, the smoother
         float more = step < 4 ? 1.0F : (step < 8 ? 1.01F : (step < 16 ? 1.05F : 1.1F));

         for (Cell c : this.cells) {
            // nothing at all would mean that nobody has looked yet
            c.gradient = Math.max(1.0E-6F, c.gradient * more);
         }
      }

      return CellSampler.pushLookupOverride(ctx.lookup, (x, z, climate) -> {
         int dx = x - this.x0;
         int dz = z - this.z0;
         if (dx < 0 || dz < 0 || dx >= SIZE * step || dz >= SIZE * step || dx % step != 0 || dz % step != 0) {
            return null;
         }

         int at = dz / step * SIZE + dx / step;
         return this.whole[at] || !climate ? this.cells[at] : null;
      });
   }

   /** Whether the sheet of the tile has this column: its own, those of the columns next to the tile, and with 4 blocks to one the 4x4 corners. */
   private static boolean made(int x, int z, int voxel) {
      x -= EDGE;
      z -= EDGE;
      boolean inX = x >= 0 && x < 32 * FINE;
      boolean inZ = z >= 0 && z < 32 * FINE;
      boolean middle = Math.floorMod(x, FINE) == 0 && Math.floorMod(z, FINE) == 0;
      if (middle && inX && inZ) {
         return true;
      } else if (voxel >= 8) {
         return middle && (inX || inZ);
      } else {
         return voxel == 4 && FINE == 2 && (x & 1) != 0 && (z & 1) != 0 && (inX || inZ);
      }
   }

   /** How steep the generator holds this column of the tile to be. */
   float steep(int cx, int cz) {
      return this.cells[(cz * FINE + EDGE) * SIZE + cx * FINE + EDGE].gradient;
   }

   /** The gentlest within a crown's reach of this column. */
   float gentlest(int cx, int cz) {
      int r = Math.max(1, Math.min(EDGE, Stands.REACH / this.step));
      int x = cx * FINE + EDGE;
      int z = cz * FINE + EDGE;
      float least = Float.MAX_VALUE;

      for (int dz = -r; dz <= r; dz++) {
         for (int dx = -r; dx <= r; dx++) {
            least = Math.min(least, this.cells[(z + dz) * SIZE + x + dx].gradient);
         }
      }

      // the columns lie apart, and a gentle spot between two of them is not seen. The next ones may be out of reach: then so much of the way
      float own = this.cells[z * SIZE + x].gradient;
      float way = Math.min(1.0F, (float)Stands.REACH / (float)this.step);
      return Math.max(0.0F, own + (least - own) * way - (this.step < 2 ? 0.0F : (this.step < 4 ? 0.02F : 0.04F)));
   }

   @Override
   public int getBlockX() {
      return this.x0;
   }

   @Override
   public int getBlockZ() {
      return this.z0;
   }

   @Override
   public int getSize() {
      return SIZE;
   }

   @Override
   public int getBorder() {
      return 0;
   }

   @Override
   public int getTotalSize() {
      return SIZE;
   }

   @Override
   public Cell[] getBacking() {
      return this.cells;
   }

   @Override
   public Cell getCellRaw(int x, int z) {
      return x < 0 || z < 0 || x >= SIZE || z >= SIZE ? Cell.empty() : this.cells[z * SIZE + x];
   }

   @Override
   public float getCellSpacing() {
      return this.step;
   }
}
