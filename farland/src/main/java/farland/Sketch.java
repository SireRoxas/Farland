package farland;

import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.cell.terrain.TerrainType;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.LookupScope;
import java.util.Arrays;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;
import stilllife.ftfbridge.FarGround;
import stilllife.ftfbridge.FarGround.Ground;

/**
 * The first look at the farthest land: the generator is asked for one column in every 64 blocks, and the land between them runs evenly from
 * one to the next. It is there some twenty times sooner than the real one, which takes its place later.
 */
final class Sketch {
   /** Blocks between two columns that are asked for. */
   private static final int STEP = Integer.getInteger("farland.sketch", 64);
   /** Four tiles of the coarsest level. */
   private static final int SPAN = 1024;
   private static final int N = SPAN / STEP + 1;
   private final Cell[] cells = new Cell[N * N];
   private final Ground[] ground = new Ground[N * N];
   @SuppressWarnings("unchecked")
   private final Holder<Biome>[] biomes = new Holder[N * N];
   private final BlockState[] rocks = new BlockState[N * N];
   private final Cell[] row = new Cell[N];
   private final float[] xs = new float[N];
   private final float[] zs = new float[N];
   private int x0;
   private int z0;
   /** The biome of the column that at() was last asked for. */
   Holder<Biome> biome;

   Sketch() {
      for (int i = 0; i < this.cells.length; i++) {
         this.cells[i] = new Cell();
      }
   }

   /** Asks for all columns of the group. Until the scope is closed every place in it has the cell of the nearest one. */
   LookupScope open(Land land, GeneratorContext ctx, int blockX, int blockZ) {
      this.x0 = blockX;
      this.z0 = blockZ;
      Arrays.fill(this.rocks, null);

      for (int z = 0; z < N; z++) {
         for (int x = 0; x < N; x++) {
            this.xs[x] = blockX + x * STEP;
            this.zs[x] = blockZ + z * STEP;
            this.row[x] = this.cells[z * N + x].reset();
         }

         ctx.heightmap.applyBatch(this.row, this.xs, this.zs, N, true, true);

         for (int x = 0; x < N; x++) {
            Cell c = this.row[x];
            if (c.terrain == TerrainType.COAST && c.height > ctx.levels.water && c.height <= ctx.levels.water(5)) {
               c.terrain = TerrainType.BEACH;
               c.continentalness = CellSampler.computeContinentalness(c, ctx.heightmap.levels(), ctx.heightmap.controlPoints());
            }
         }
      }

      // how steep it is between them: by itself no column knows
      for (int z = 0; z < N; z++) {
         for (int x = 0; x < N; x++) {
            float h = this.height(x, z);
            float a = this.height(Math.min(x + 1, N - 1), z) - this.height(Math.max(x - 1, 0), z);
            float b = this.height(x, Math.min(z + 1, N - 1)) - this.height(x, Math.max(z - 1, 0));
            float scale = ctx.levels.terrainScaleFactor / (2.0F * STEP);
            this.cells[z * N + x].gradient = Math.max(1.0E-6F, (float)Math.hypot(a, b) * scale * 0.6F);
         }
      }

      LookupScope scope = CellSampler.pushLookupOverride(ctx.lookup, (x, z, climate) -> {
         int i = Math.floorDiv(x - blockX + STEP / 2, STEP);
         int j = Math.floorDiv(z - blockZ + STEP / 2, STEP);
         return i >= 0 && j >= 0 && i < N && j < N ? this.cells[j * N + i] : null;
      });

      try {
         for (int i = 0; i < N * N; i++) {
            if (i % N == 0) {
               land.go();
            }

            int x = blockX + i % N * STEP;
            int z = blockZ + i / N * STEP;
            Ground g = this.ground[i] = FarGround.coarse(x, z);
            this.biomes[i] = land.biome(QuartPos.fromBlock(x), QuartPos.fromBlock(g.y()), QuartPos.fromBlock(z));
         }
      } catch (Throwable t) {
         scope.close();
         throw t;
      }

      return scope;
   }

   /** The rock of a place: that of the nearest column. */
   BlockState rock(int x, int y, int z) {
      int i = Math.clamp((x - this.x0 + STEP / 2) / STEP, 0, N - 1);
      int j = Math.clamp((z - this.z0 + STEP / 2) / STEP, 0, N - 1);
      BlockState s = this.rocks[j * N + i];
      return s != null ? s : (this.rocks[j * N + i] = FarGround.rockAt(this.x0 + i * STEP, y, this.z0 + j * STEP));
   }

   private float height(int x, int z) {
      return this.cells[z * N + x].height;
   }

   /** The ground at a place of the group. */
   Ground at(int blockX, int blockZ) {
      float fx = (float)(blockX - this.x0) / STEP;
      float fz = (float)(blockZ - this.z0) / STEP;
      int i = Math.min((int)fx, N - 2);
      int j = Math.min((int)fz, N - 2);
      float u = fx - i;
      float v = fz - j;
      float y = 0.0F;
      int top = Integer.MIN_VALUE;

      for (int k = 0; k < 4; k++) {
         Ground g = this.ground[(j + (k >> 1)) * N + i + (k & 1)];
         y += g.y() * weight(k, u, v);
         if (g.top() > g.y()) {
            top = Math.max(top, g.top());
         }
      }

      int high = Math.round(y);
      boolean wet = top > high;
      // what lies on it is that of the nearest column that is as wet or dry
      int best = -1;
      float most = -1.0F;

      for (int k = 0; k < 4; k++) {
         int at = (j + (k >> 1)) * N + i + (k & 1);
         Ground g = this.ground[at];
         float w = weight(k, u, v) + (g.top() > g.y() == wet ? 1.0F : 0.0F);
         if (w > most) {
            most = w;
            best = at;
         }
      }

      this.biome = this.biomes[best];
      Ground g = this.ground[best];
      return new Ground(0L, high, wet ? top : high, g.under(), g.drawn());
   }

   private static float weight(int k, float u, float v) {
      return ((k & 1) == 0 ? 1.0F - u : u) * ((k >> 1) == 0 ? 1.0F - v : v);
   }
}
