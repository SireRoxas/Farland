package farland;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import it.unimi.dsi.fastutil.HashCommon;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import stilllife.ftfbridge.FarGround;
import stilllife.ftfbridge.FarGround.Ground;

/**
 * How snow lies, learned from every chunk that is grown whole: how much of the ground is white so far over the snow line, that steep, and
 * turned to the sun or away from it. Land that is only sketched gets its share by that, whatever mod has laid the snow.
 */
final class Drifts {
   private static final int LOW = -256;
   private static final int BAND = 16;
   private static final int BANDS = 40;
   private static final float[] STEEP = {0.2F, 0.4F, 0.6F, 0.85F, 1.15F};
   private static final int SIDES = 3;
   /** So many columns make a share worth something. */
   private static final int ENOUGH = 60;
   private static final int GRID = 8;
   private static final float[][] RANKS = {ranks(0), ranks(1), ranks(2), ranks(3), ranks(4)};
   private final Land land;
   private final AtomicIntegerArray seen = new AtomicIntegerArray(BANDS * (STEEP.length + 1) * SIDES);
   private final AtomicIntegerArray white = new AtomicIntegerArray(seen.length());
   private final Map<Long, Float> lines = new ConcurrentHashMap<>();

   Drifts(Land land) {
      this.land = land;
   }

   private static int band(float over) {
      return Math.max(0, Math.min(BANDS - 1, (int)Math.floor((over - LOW) / BAND)));
   }

   private static int steep(float slope) {
      int i = 0;
      while (i < STEEP.length && slope >= STEEP[i]) {
         i++;
      }
      return i;
   }

   /** South: how much the land falls that way, to a block. */
   private static int side(float south) {
      return south > 0.3F ? 1 : (south < -0.3F ? 2 : 0);
   }

   private static int at(int band, int steep, int side) {
      return (band * (STEEP.length + 1) + steep) * SIDES + side;
   }

   /** Height of the snow line at a corner of the grid. Asking for it costs the land around, so it is asked for rarely and kept. */
   private float corner(int gx, int gz) {
      return this.lines.computeIfAbsent((long)gx << 32 | gz & 0xFFFFFFFFL, k -> {
         int cx = gx << GRID - 4;
         int cz = gz << GRID - 4;
         float over = FarGround.snow(cx, cz);
         if (Float.isInfinite(over) || Float.isNaN(over)) {
            return Float.NaN;
         }
         int high = Integer.MIN_VALUE;
         for (int i = 0; i < 5; i++) {
            high = Math.max(high, FarGround.coarse((cx << 4) + (i == 4 ? 8 : (i & 1) * 15), (cz << 4) + (i == 4 ? 8 : (i >> 1) * 15)).y());
         }
         return high - over;
      });
   }

   private float line(int x, int z) {
      int size = 1 << GRID;
      int gx = x >> GRID;
      int gz = z >> GRID;
      float u = (float)(x & size - 1) / size;
      float v = (float)(z & size - 1) / size;
      float a = this.corner(gx, gz);
      float b = this.corner(gx + 1, gz);
      float c = this.corner(gx, gz + 1);
      float d = this.corner(gx + 1, gz + 1);
      return (a + (b - a) * u) * (1.0F - v) + (c + (d - c) * u) * v;
   }

   /** Takes note of a chunk with all that has grown in it. */
   void learn(int cx, int cz, Ground[] ground, Woods.Things things, byte[] steepness) {
      float line = this.line((cx << 4) + 8, (cz << 4) + 8);
      if (Float.isNaN(line)) {
         return;
      }

      byte[] is = new byte[256];
      int top = Integer.MIN_VALUE;

      for (int c = 0; c < 256; c++) {
         Ground g = ground[c];
         top = Math.max(top, g.y());
         is[c] = (byte)(g.top() > g.y() ? 2 : (g.drawn().length > 0 && g.drawn()[0].is(BlockTags.SNOW) ? 1 : 0));
      }

      if (top - line < LOW) {
         return;
      }

      for (int k = 0; k < things.at().length; k++) {
         int c = things.at()[k] & 0xFF;
         int up = (things.at()[k] >> 8) - ground[c].y();
         BlockState s = things.states()[k];
         if (up >= 0 && up <= 2 && s.is(BlockTags.SNOW) && is[c] == 0) {
            is[c] = 1;
         } else if (up > 0 && Woods.big(s)) {
            is[c] = 2;
         }
      }

      for (int z = 2; z < 14; z += 2) {
         for (int x = 2; x < 14; x += 2) {
            int c = z << 4 | x;
            if (is[c] != 2) {
               float b = (ground[c + 32].y() - ground[c - 32].y()) / 4.0F;
               int i = at(band(ground[c].y() - line), steep((steepness[c] & 255) / 100.0F), side(-b));
               if (this.seen.get(i) < 1 << 28) {
                  this.seen.incrementAndGet(i);
                  this.white.addAndGet(i, is[c]);
               }
            }
         }
      }
   }

   /** Whether this column of a sketch is white. Slope: how steep the generator holds it to be; south: how much it falls that way. */
   boolean white(int x, int y, int z, float slope, float south, boolean guess, int step) {
      float line = this.line(x, z);
      if (Float.isNaN(line)) {
         return guess;
      }
      float over = y - line;
      if (over < LOW) {
         return false;
      }

      int band = band(over);
      int steep = steep(slope);
      int side = side(south);
      int n = 0;
      int w = 0;

      // the more alike the better, but some must be there
      for (int wide = 0; wide < 5 && n < ENOUGH; wide++) {
         n = 0;
         w = 0;
         for (int b = Math.max(0, band - wide); b <= Math.min(BANDS - 1, band + wide); b++) {
            for (int s = 0; s < SIDES; s++) {
               if (wide > 1 || s == side) {
                  n += this.seen.get(at(b, steep, s));
                  w += this.white.get(at(b, steep, s));
               }
            }
         }
      }

      if (n < ENOUGH) {
         return guess;
      }

      return lies(x, z, step < 6 ? 0 : (step < 12 ? 1 : 2)) * n < w;
   }

   /** From 0 to 1, all of it as often: where little snow lies, it lies where this is least. So it makes fields and no chessboard. */
   /** The same for trees: from 0 to 1, near things alike. */
   static float stands(int x, int z, int step) {
      return lies(x, z, step < 6 ? 3 : 4);
   }

   private static float lies(int x, int z, int far) {
      float v = field(x, z, far);
      float[] ranks = RANKS[far];
      int low = 0;
      int high = ranks.length - 1;

      while (low < high) {
         int mid = low + high >> 1;
         if (ranks[mid] < v) {
            low = mid + 1;
         } else {
            high = mid;
         }
      }

      return (float)low / (float)ranks.length;
   }

   /** Fields no smaller than a few blocks of the tile: smaller ones would be speckles again. */
   private static float field(int x, int z, int far) {
      if (far > 2) {
         return far == 3
            ? 0.3F * smooth(x, z, 26.0F, 0x1B873) + 0.7F * smooth(x, z, 7.0F, 0x6A09E)
            : corner(x >> 3, z >> 3, 0x6A09E);
      }

      if (far > 0) {
         return far == 1
            ? 0.65F * smooth(x, z, 44.0F, 0x5D1F7) + 0.35F * smooth(x, z, 100.0F, 0x3E2B1)
            : 0.3F * smooth(x, z, 60.0F, 0x5D1F7) + 0.7F * smooth(x, z, 100.0F, 0x3E2B1);
      }

      return 0.5F * smooth(x, z, 44.0F, 0x5D1F7) + 0.32F * smooth(x, z, 17.0F, 0x2B9A3) + 0.18F * smooth(x, z, 6.0F, 0x71C55);
   }

   private static float smooth(int x, int z, float wide, int salt) {
      float u = (float)x / wide;
      float v = (float)z / wide;
      int gx = (int)Math.floor(u);
      int gz = (int)Math.floor(v);
      u -= (float)gx;
      v -= (float)gz;
      u = u * u * (3.0F - 2.0F * u);
      v = v * v * (3.0F - 2.0F * v);
      float a = corner(gx, gz, salt) * (1.0F - u) + corner(gx + 1, gz, salt) * u;
      float b = corner(gx, gz + 1, salt) * (1.0F - u) + corner(gx + 1, gz + 1, salt) * u;
      return a * (1.0F - v) + b * v;
   }

   private static float corner(int gx, int gz, int salt) {
      return (float)(HashCommon.mix((long)gx << 32 ^ (long)gz & 4294967295L ^ (long)salt << 20) >>> 20 & 65535L) / 65536.0F;
   }

   private static float[] ranks(int far) {
      float[] all = new float[16384];

      for (int i = 0; i < all.length; i++) {
         all[i] = field((i & 127) * 37, (i >> 7) * 41, far);
      }

      Arrays.sort(all);
      float[] out = new float[512];

      for (int i = 0; i < out.length; i++) {
         out[i] = all[i * 32 + 16];
      }

      return out;
   }

   void save(DataOutputStream out) throws IOException {
      for (int i = 0; i < this.seen.length(); i++) {
         out.writeInt(this.seen.get(i));
         out.writeInt(this.white.get(i));
      }
   }

   void load(DataInputStream in) throws IOException {
      for (int i = 0; i < this.seen.length(); i++) {
         this.seen.set(i, in.readInt());
         this.white.set(i, in.readInt());
      }
   }
}
