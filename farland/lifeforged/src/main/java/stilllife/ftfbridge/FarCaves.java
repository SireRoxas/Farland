package stilllife.ftfbridge;

import java.util.concurrent.atomic.AtomicReferenceArray;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;

/**
 * Caves for distant land: only those that open to the surface can be seen from afar, about one chunk in a hundred. A quick
 * look under the ground of each chunk tells whether there may be one; there the game's own noise is worked out, just for the
 * blocks under the surface, and what the sky reaches is taken out of the ground.
 */
public final class FarCaves {
   /** How far under the ground a cave is followed. */
   private static final int DEEP = 40;
   private static final int[] LOOK = {3, 7, 11, 16};
   private static final int KEPT = 1 << 14;

   /** What is taken out of a chunk: y << 8 | z << 4 | x, and per block how far the sky is and whether water fills it. */
   public record Cut(long key, int[] at, byte[] dark, boolean[] wet) {
   }

   private static final class Raw {
      final long key;
      final int bottom;
      final int height;
      /** 0 solid, 1 air, 2 water. */
      final byte[] is;

      Raw(long key, int bottom, int height) {
         this.key = key;
         this.bottom = bottom;
         this.height = height;
         this.is = new byte[height * 256];
      }

      int get(int x, int y, int z) {
         return y < this.bottom || y >= this.bottom + this.height ? 0 : this.is[(y - this.bottom) << 8 | z << 4 | x];
      }
   }

   private record Hint(long key, boolean maybe) {
   }

   private static final int[] NONE = {};
   private final ServerLevel level;
   private final RandomState random;
   private final NoiseGeneratorSettings settings;
   private final Aquifer.FluidPicker fluids;
   private final AtomicReferenceArray<Hint> hints = new AtomicReferenceArray<>(KEPT);
   private final AtomicReferenceArray<Raw> raws = new AtomicReferenceArray<>(1 << 10);
   private final AtomicReferenceArray<Cut> cuts = new AtomicReferenceArray<>(KEPT);
   private volatile boolean broken;

   public FarCaves(ServerLevel level, NoiseGeneratorSettings settings, RandomState random) {
      this.level = level;
      this.settings = settings;
      this.random = random;
      Aquifer.FluidStatus lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
      Aquifer.FluidStatus sea = new Aquifer.FluidStatus(settings.seaLevel(), settings.defaultFluid());
      int low = Math.min(-54, settings.seaLevel());
      this.fluids = (x, y, z) -> y < low ? lava : sea;
   }

   private static int slot(long key, int of) {
      return (int)it.unimi.dsi.fastutil.HashCommon.mix(key) & of - 1;
   }

   /** On a thread that has FarGround open, exact. Null: nothing. */
   public Cut at(int cx, int cz) {
      if (this.broken) {
         return null;
      }

      long key = ChunkPos.asLong(cx, cz);
      Cut c = this.cuts.get(slot(key, KEPT));
      if (c == null || c.key != key) {
         try {
            c = this.make(key, cx, cz);
         } catch (RuntimeException | LinkageError e) {
            this.broken = true;
            StillLifeFtfBridge.LOG.warn("[{}] distant ground: no caves in it", StillLifeFtfBridge.MOD_ID, e);
            return null;
         }

         this.cuts.set(slot(key, KEPT), c);
      }

      return c.at.length == 0 ? null : c;
   }

   private boolean maybe(int cx, int cz) {
      long key = ChunkPos.asLong(cx, cz);
      Hint h = this.hints.get(slot(key, KEPT));
      if (h == null || h.key != key) {
         h = new Hint(key, this.look(cx, cz));
         this.hints.set(slot(key, KEPT), h);
      }

      return h.maybe;
   }

   private boolean look(int cx, int cz) {
      DensityFunction density = this.random.router().finalDensity();
      int sea = this.settings.seaLevel();
      for (int i = 0; i < 16; i++) {
         int x = (cx << 4) + (i & 3) * 4 + 2;
         int z = (cz << 4) + (i >> 2) * 4 + 2;
         int y = FarGround.at(x, z).y();
         if (y < sea - 1) {
            // under water nobody sees it from afar
            continue;
         }

         for (int d : LOOK) {
            if (density.compute(new DensityFunction.SinglePointContext(x, y - d, z)) <= 0.0) {
               return true;
            }
         }
      }

      return false;
   }

   private Raw raw(int cx, int cz) {
      long key = ChunkPos.asLong(cx, cz);
      Raw r = this.raws.get(slot(key, 1 << 10));
      if (r == null || r.key != key) {
         r = this.noise(key, cx, cz);
         this.raws.set(slot(key, 1 << 10), r);
      }

      return r;
   }

   private static final class Shape extends NoiseChunk {
      Shape(RandomState random, int x, int z, NoiseSettings size, NoiseGeneratorSettings settings, Aquifer.FluidPicker fluids) {
         super(16 / size.getCellWidth(), random, x, z, size, DensityFunctions.BeardifierMarker.INSTANCE, settings, fluids, Blender.empty());
      }

      BlockState state() {
         return this.getInterpolatedState();
      }
   }

   /** As NoiseBasedChunkGenerator fills a chunk, for the blocks under the surface. */
   private Raw noise(long key, int cx, int cz) {
      int x0 = cx << 4;
      int z0 = cz << 4;
      int low = Integer.MAX_VALUE;
      int high = Integer.MIN_VALUE;
      for (int i = 0; i < 256; i++) {
         int y = FarGround.at(x0 + (i & 15), z0 + (i >> 4)).y();
         low = Math.min(low, y);
         high = Math.max(high, y);
      }

      NoiseSettings whole = this.settings.noiseSettings().clampToHeightAccessor(this.level);
      int cell = whole.getCellHeight();
      int bottom = Math.max(whole.minY(), Math.floorDiv(low - DEEP, 16) * 16);
      int height = Math.min(whole.minY() + whole.height(), Math.floorDiv(high + 16, 16) * 16) - bottom;
      Raw out = new Raw(key, bottom, height);
      Shape shape = new Shape(this.random, x0, z0, new NoiseSettings(bottom, height, whole.noiseSizeHorizontal(), whole.noiseSizeVertical()), this.settings, this.fluids);
      int wide = whole.getCellWidth();
      int from = Math.floorDiv(bottom, cell);
      shape.initializeForFirstCellX();
      for (int i = 0; i < 16 / wide; i++) {
         shape.advanceCellX(i);
         for (int j = 0; j < 16 / wide; j++) {
            for (int k = height / cell - 1; k >= 0; k--) {
               shape.selectCellYZ(k, j);
               for (int dy = cell - 1; dy >= 0; dy--) {
                  int y = (from + k) * cell + dy;
                  shape.updateForY(y, (double)dy / cell);
                  for (int dx = 0; dx < wide; dx++) {
                     int x = x0 + i * wide + dx;
                     shape.updateForX(x, (double)dx / wide);
                     for (int dz = 0; dz < wide; dz++) {
                        int z = z0 + j * wide + dz;
                        shape.updateForZ(z, (double)dz / wide);
                        BlockState s = shape.state();
                        if (s != null && !s.blocksMotion()) {
                           out.is[(y - bottom) << 8 | (z & 15) << 4 | x & 15] = (byte)(s.getFluidState().isEmpty() ? 1 : 2);
                        }
                     }
                  }
               }
            }
         }

         shape.swapSlices();
      }

      shape.stopInterpolation();
      return out;
   }

   /** The three by three chunks around while the sky finds its way in. */
   private final class Sky {
      final int cx;
      final int cz;
      final Raw[] raw = new Raw[9];
      final int[] ground = new int[48 * 48];

      Sky(int cx, int cz) {
         this.cx = cx;
         this.cz = cz;
         java.util.Arrays.fill(this.ground, Integer.MIN_VALUE);
      }

      int ground(int x, int z) {
         int i = z * 48 + x;
         if (this.ground[i] == Integer.MIN_VALUE) {
            this.ground[i] = FarGround.at((this.cx - 1 << 4) + x, (this.cz - 1 << 4) + z).y();
         }

         return this.ground[i];
      }

      int get(int x, int y, int z) {
         int i = (z >> 4) * 3 + (x >> 4);
         Raw r = this.raw[i];
         if (r == null) {
            this.raw[i] = r = FarCaves.this.raw(this.cx - 1 + (x >> 4), this.cz - 1 + (z >> 4));
         }

         return r.get(x & 15, y, z & 15);
      }
   }

   private Cut make(long key, int cx, int cz) {
      Cut none = new Cut(key, NONE, null, null);
      boolean any = false;
      for (int i = 0; i < 9 && !any; i++) {
         any = this.maybe(cx - 1 + i % 3, cz - 1 + i / 3);
      }

      if (!any) {
         return none;
      }

      Sky sky = new Sky(cx, cz);
      it.unimi.dsi.fastutil.ints.IntArrayList queue = new it.unimi.dsi.fastutil.ints.IntArrayList();
      it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap seen = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
      int minY = this.level.getMinBuildHeight();
      // open to the sky: the top block itself, and what a lower column beside it leaves bare
      for (int z = 1; z < 47; z++) {
         for (int x = 1; x < 47; x++) {
            int y = sky.ground(x, z);
            int low = Math.min(Math.min(sky.ground(x - 1, z), sky.ground(x + 1, z)), Math.min(sky.ground(x, z - 1), sky.ground(x, z + 1)));
            for (int yy = y; yy > Math.min(low, y - 1) && yy > y - DEEP; yy--) {
               if (sky.get(x, yy, z) != 0) {
                  int p = yy - minY << 12 | z << 6 | x;
                  if (seen.putIfAbsent(p, 1) == 0) {
                     queue.add(p);
                  }
               }
            }
         }
      }

      for (int n = 0; n < queue.size(); n++) {
         int p = queue.getInt(n);
         int x = p & 63;
         int z = p >> 6 & 63;
         int y = (p >> 12) + minY;
         int far = seen.get(p);
         for (int i = 0; i < 6; i++) {
            int nx = x + (i == 0 ? 1 : i == 1 ? -1 : 0);
            int nz = z + (i == 2 ? 1 : i == 3 ? -1 : 0);
            int ny = y + (i == 4 ? 1 : i == 5 ? -1 : 0);
            if (nx < 0 || nz < 0 || nx > 47 || nz > 47) {
               continue;
            }

            int g = sky.ground(nx, nz);
            if (ny > g || ny <= g - DEEP || sky.get(nx, ny, nz) == 0) {
               continue;
            }

            int q = ny - minY << 12 | nz << 6 | nx;
            if (seen.putIfAbsent(q, far + 1) == 0) {
               queue.add(q);
            }
         }
      }

      int n = 0;
      for (int i = 0; i < queue.size(); i++) {
         int p = queue.getInt(i);
         n += (p >> 4 & 3) == 1 && (p >> 10 & 3) == 1 ? 1 : 0;
      }

      if (n == 0) {
         return none;
      }

      int[] at = new int[n];
      byte[] dark = new byte[n];
      boolean[] wet = new boolean[n];
      n = 0;
      for (int i = 0; i < queue.size(); i++) {
         int p = queue.getInt(i);
         if ((p >> 4 & 3) == 1 && (p >> 10 & 3) == 1) {
            int y = (p >> 12) + minY;
            at[n] = y << 8 | (p >> 6 & 15) << 4 | p & 15;
            dark[n] = (byte)Math.min(15, seen.get(p));
            wet[n++] = sky.get(p & 63, y, p >> 6 & 63) == 2;
         }
      }

      return new Cut(key, at, dark, wet);
   }
}
