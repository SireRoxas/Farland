package stilllife.ftfbridge;

import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler;
import it.unimi.dsi.fastutil.HashCommon;

/**
 * FreeTerraForged's land for a whole far tile at once. Its noise has a way of its own for many places in a row, several
 * times quicker than one after the other (that is how its author's own distant land got fast): what the columns of a tile
 * are going to ask for is worked out before, row by row. What is not among it is worked out as always.
 */
final class FarCells {
   private static final int TABLE = 1 << 15;
   private static final ThreadLocal<FarCells> MINE = ThreadLocal.withInitial(FarCells::new);
   static final java.util.Map<String, java.util.concurrent.atomic.AtomicInteger> ASKED = Boolean.getBoolean("farland.cost") ? new java.util.concurrent.ConcurrentHashMap<>() : null;

   private final long[] keys = new long[TABLE];
   private final int[] at = new int[TABLE];
   private int stamp;
   private final int[] stamps = new int[TABLE];
   private Cell[] cells = new Cell[0];
   private int n;
   private float[] xs = new float[0];
   private float[] zs = new float[0];
   private Cell[] row = new Cell[0];
   private CellSampler.LookupScope scope;
   private int x0;
   private int z0;
   private int step;

   /**
    * From here to close() this thread's land comes from here, for n columns each way, every step blocks from the corner on:
    * the middle of each, those right beside it (how steep is it?), and where its biome and its snow line are read.
    */
   static void open(GeneratorContext ctx, int x0, int z0, int step, int n) {
      close();
      FarCells f = MINE.get();
      f.stamp++;
      f.n = 0;
      f.x0 = x0;
      f.z0 = z0;
      f.step = step;
      int half = step >> 1;
      if (step >= 8) {
         // the ground 24 blocks around tells the snow line
         f.sheet(ctx, x0 + half - 24, z0 + half, step == 8 ? 8 : 16, step == 8 ? n + 6 : n + 3, n);
         f.sheet(ctx, x0 + half, z0 + half - 24, step == 8 ? 8 : 16, n, step == 8 ? n + 6 : n + 3);
         if (step == 16) {
            f.sheet(ctx, x0 + half, z0 + half, step, n, n);
         }
      } else {
         f.sheet(ctx, x0 + half, z0 + half, step, n, n);
         int quarts = n * step >> 2;
         f.sheet(ctx, x0 - 24, z0, 4, quarts + 12, quarts);
         f.sheet(ctx, x0, z0 - 24, 4, quarts, quarts + 12);
      }

      f.sheet(ctx, x0 + half + 1, z0 + half, step, n, n);
      f.sheet(ctx, x0 + half, z0 + half + 1, step, n, n);
      f.scope = CellSampler.pushLookupOverride(ctx.lookup, f::find);
   }

   static void close() {
      FarCells f = MINE.get();
      if (f.scope != null) {
         try {
            f.scope.close();
         } catch (RuntimeException e) {
            // left open by a tile that failed
         }

         f.scope = null;
      }
   }

   private void sheet(GeneratorContext ctx, int x0, int z0, int step, int n, int m0) {
      if (this.xs.length < n) {
         this.xs = new float[n];
         this.zs = new float[n];
         this.row = new Cell[n];
      }

      for (int j = 0; j < m0; j++) {
         int z = z0 + j * step;
         int m = 0;
         for (int i = 0; i < n; i++) {
            int x = x0 + i * step;
            Cell c = this.put(x, z);
            if (c != null) {
               this.xs[m] = x;
               this.zs[m] = z;
               this.row[m++] = c;
            }
         }

         if (m > 0) {
            ctx.heightmap.applyBatch(this.row, this.xs, this.zs, m, true, true);
            for (int i = 0; i < m; i++) {
               beach(ctx, this.row[i]);
            }
         }
      }
   }

   /** As WorldLookup does after it. */
   private static void beach(GeneratorContext ctx, Cell cell) {
      if (cell.terrain == etcodehome.freeterraforged.world.worldgen.cell.terrain.TerrainType.COAST && cell.height > ctx.levels.water && cell.height <= ctx.levels.water(5)) {
         cell.terrain = etcodehome.freeterraforged.world.worldgen.cell.terrain.TerrainType.BEACH;
         cell.continentalness = CellSampler.computeContinentalness(cell, ctx.heightmap.levels(), ctx.heightmap.controlPoints());
      }
   }

   /** Null: there already. */
   private Cell put(int x, int z) {
      long key = (long)x << 32 | z & 0xFFFFFFFFL;
      int slot = (int)HashCommon.mix(key) & TABLE - 1;
      while (this.stamps[slot] == this.stamp) {
         if (this.keys[slot] == key) {
            return null;
         }

         slot = slot + 1 & TABLE - 1;
      }

      if (this.n == this.cells.length) {
         this.cells = java.util.Arrays.copyOf(this.cells, Math.max(4096, this.n * 2));
      }

      Cell c = this.cells[this.n];
      if (c == null) {
         this.cells[this.n] = c = new Cell();
      } else {
         c.reset();
      }

      this.keys[slot] = key;
      this.stamps[slot] = this.stamp;
      this.at[slot] = this.n++;
      return c;
   }

   private Cell find(int x, int z, boolean climate) {
      Cell c = this.get(x, z);
      if (c == null && this.step >= 4) {
         // where sea meets land the game looks at all blocks around for a dry one: here a far block is wet or dry
         int half = this.step >> 1;
         int mx = Math.floorDiv(x - this.x0, this.step) * this.step + this.x0 + half;
         int mz = Math.floorDiv(z - this.z0, this.step) * this.step + this.z0 + half;
         if (Math.abs(x - mx) + Math.abs(z - mz) > 1) {
            c = this.get(mx, mz);
         }
      }

      if (ASKED != null) {
         ASKED.computeIfAbsent(this.step + (c != null ? " found" : " miss " + Math.floorMod(x - this.x0, this.step) + "," + Math.floorMod(z - this.z0, this.step)),
            k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
      }

      return c;
   }

   private Cell get(int x, int z) {
      long key = (long)x << 32 | z & 0xFFFFFFFFL;
      int slot = (int)HashCommon.mix(key) & TABLE - 1;
      while (this.stamps[slot] == this.stamp) {
         if (this.keys[slot] == key) {
            return this.cells[this.at[slot]];
         }

         slot = slot + 1 & TABLE - 1;
      }

      return null;
   }

   static void tell() {
      if (ASKED != null) {
         ASKED.entrySet().stream().sorted((a, b) -> b.getValue().get() - a.getValue().get()).limit(40).forEach(e -> System.out.println("[pv] CELLS " + e.getKey() + ": " + e.getValue()));
      }
   }
}
