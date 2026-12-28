package farland;

import it.unimi.dsi.fastutil.HashCommon;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicIntegerArray;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.biome.Biome;
import stilllife.ftfbridge.FarGround.Ground;

/**
 * How much of a biome is under trees, by how steep it is where a tree could stand: the gentlest place within a crown's reach. A cliff in a
 * wood has the crowns of its neighbours over it, a whole mountain side as steep has none. Learned from all land that is grown whole.
 */
final class Stands {
   /** What is lower than this is a bush or a fallen trunk, and no tree. */
   static final int TALL = 3;
   /** A crown reaches so far. */
   static final int REACH = 4;
   private static final int STEP = 10;
   private static final int KINDS = 16;
   private static final int ENOUGH = 48;
   /** Columns of about ten chunks. */
   private static final int PLENTY = 640;
   private static final float[] FADES = {0.0F, 0.2F, 0.4F, 0.6F};
   private final Map<Holder<Biome>, AtomicIntegerArray> known = new ConcurrentHashMap<>();
   /** In all biomes with trees, for each kind: rock, how much of it under trees, soil, how much of it. */
   private final AtomicIntegerArray all = new AtomicIntegerArray(KINDS * 4);

   /** For each column of a chunk the gentlest within reach, in hundredths. */
   static byte[] gentlest(byte[] steep) {
      byte[] pass = new byte[256];
      byte[] out = new byte[256];

      for (int c = 0; c < 256; c++) {
         int least = 255;
         for (int x = Math.max(0, (c & 15) - REACH); x <= Math.min(15, (c & 15) + REACH); x++) {
            least = Math.min(least, steep[c & 240 | x] & 255);
         }
         pass[c] = (byte)least;
      }

      for (int c = 0; c < 256; c++) {
         int least = 255;
         for (int z = Math.max(0, (c >> 4) - REACH); z <= Math.min(15, (c >> 4) + REACH); z++) {
            least = Math.min(least, pass[z << 4 | c & 15] & 255);
         }
         out[c] = (byte)least;
      }

      return out;
   }

   /** Takes note of a chunk. Biomes: one for each four by four columns. */
   void learn(Holder<Biome>[] biomes, Ground[] ground, Woods.Things things, byte[] gentlest, boolean[] rock) {
      boolean[] tall = new boolean[256];

      for (int k = 0; k < things.at().length; k++) {
         int c = things.at()[k] & 0xFF;
         tall[c] |= things.at()[k] >> 8 >= ground[c].y() + TALL && Woods.big(things.states()[k]);
      }

      // only from where all within reach is known
      for (int z = REACH; z < 16 - REACH; z++) {
         for (int x = REACH; x < 16 - REACH; x++) {
            int c = z << 4 | x;
            if (ground[c].top() <= ground[c].y()) {
               AtomicIntegerArray of = this.known.computeIfAbsent(biomes[z >> 2 << 2 | x >> 2], b -> new AtomicIntegerArray(KINDS * 4));
               int kind = Math.min(KINDS - 1, (gentlest[c] & 255) / STEP) + (rock[c] ? KINDS : 0);
               if (of.get(kind * 2) < 1 << 26) {
                  of.incrementAndGet(kind * 2);
                  of.addAndGet(kind * 2 + 1, tall[c] ? 1 : 0);
                  // (only woods: a desert's rock says nothing)
                  if (of.get(1) * 4 > of.get(0) && this.all.get(kind % KINDS * 4 + (kind < KINDS ? 2 : 0)) < 1 << 26) {
                     this.all.incrementAndGet(kind % KINDS * 4 + (kind < KINDS ? 2 : 0));
                     this.all.addAndGet(kind % KINDS * 4 + (kind < KINDS ? 3 : 1), tall[c] ? 1 : 0);
                  }
               }
            }
         }
      }
   }

   /** Which part of such land is under trees, or less than 0 if too little is known. Rock has only the crowns of what stands beside it. */
   float share(Holder<Biome> biome, int gentlest, boolean rock) {
      AtomicIntegerArray of = this.known.get(biome);
      if (of == null) {
         return -1.0F;
      }

      if (!rock) {
         float own = share(of, gentlest, 0);
         own = own >= 0.0F ? own : share(of, gentlest, KINDS * 2);
         int k = Math.min(KINDS - 1, gentlest / STEP);
         return of.get(k * 2) >= PLENTY ? own : Math.min(own, this.most(k, 2));
      }

      // rock is rare where trees are: until enough of it was seen here, it has as much less than the soil as in all other land
      int kind = Math.min(KINDS - 1, gentlest / STEP);
      int from = KINDS * 2 + kind * 2;
      float n = of.get(from) + 0.2F * ((kind > 0 ? of.get(from - 2) : 0) + (kind < KINDS - 1 ? of.get(from + 2) : 0));
      float w = of.get(from + 1) + 0.2F * ((kind > 0 ? of.get(from - 1) : 0) + (kind < KINDS - 1 ? of.get(from + 3) : 0));
      if (n >= PLENTY) {
         return w / n;
      }

      float soil = share(of, gentlest, 0);
      if (soil < 0.0F) {
         return n >= ENOUGH ? w / n : -1.0F;
      }

      float guess = Math.min(soil * this.less(kind), this.most(kind, 0));
      return (w + (PLENTY - n) * guess) / PLENTY;
   }

   /**
    * No more than this is under trees where it is steep, whatever the biome: three times as much as in all of them. What is known of a biome is
    * mostly of its gentle parts, and says little about its cliffs.
    */
   private float most(int kind, int from) {
      float least = 1.0F;

      for (int k = 4; k <= kind; k++) {
         least = Math.min(least, 3.0F * (this.all.get(k * 4 + from + 1) + 4.0F) / (this.all.get(k * 4 + from) + 200.0F));
      }

      return least;
   }

   /** How much less is under trees on rock than on soil as steep, all over. */
   private float less(int kind) {
      int of = kind * 4;
      float rock = this.all.get(of);
      float soil = this.all.get(of + 2);
      float usual = 0.3F;
      if (soil < PLENTY || this.all.get(of + 3) == 0) {
         return usual;
      }

      float is = Math.min(1.0F, (this.all.get(of + 1) + usual * PLENTY * this.all.get(of + 3) / soil) / (rock + PLENTY) * soil / this.all.get(of + 3));
      return is;
   }

   private static float share(AtomicIntegerArray of, int gentlest, int from) {
      int kind = Math.min(KINDS - 1, gentlest / STEP);

      // as steep as this counts most, but one glade is not the whole wood: where few chunks are known, those nearly as steep count too
      for (float fade : FADES) {
         float n = 0.0F;
         float w = 0.0F;
         float by = 1.0F;

         for (int d = 0; d < KINDS && by > 0.01F; d++, by *= fade) {
            for (int k = kind - d; k <= kind + d; k += Math.max(1, 2 * d)) {
               if (k >= 0 && k < KINDS) {
                  n += by * of.get(from + k * 2);
                  w += by * of.get(from + k * 2 + 1);
               }
            }
         }

         if (n >= PLENTY) {
            return w / n;
         }
      }

      // steeper than all that was seen: no more than on the steepest
      for (int k = kind; k >= 0; k--) {
         if (of.get(from + k * 2) >= ENOUGH) {
            float there = (float)of.get(from + k * 2 + 1) / of.get(from + k * 2);
            return kind > k + 2 ? there * 0.3F : there;
         }
      }

      return -1.0F;
   }

   /** Whether a voxel is under trees when so large a part of such land is: they stand together, but not in rows of squares. */
   static boolean wooded(float share, int x, int z, int step) {
      return Drifts.stands(x, z, step) < share;
   }


   void save(DataOutputStream out) throws IOException {
      List<Entry<Holder<Biome>, AtomicIntegerArray>> all = new ArrayList<>();
      for (Entry<Holder<Biome>, AtomicIntegerArray> e : this.known.entrySet()) {
         if (e.getKey().unwrapKey().isPresent()) {
            all.add(e);
         }
      }

      for (int i = 0; i < KINDS * 4; i++) {
         out.writeInt(this.all.get(i));
      }

      out.writeInt(all.size());

      for (Entry<Holder<Biome>, AtomicIntegerArray> e : all) {
         out.writeUTF(e.getKey().unwrapKey().get().location().toString());
         for (int i = 0; i < KINDS * 4; i++) {
            out.writeInt(e.getValue().get(i));
         }
      }
   }

   /** Something to go by until enough has been seen: how it was in another world. It weighs as little as a few chunks. */
   void begin(Registry<Biome> biomes) {
      try (java.io.InputStream in = Stands.class.getResourceAsStream("/farland-stands.bin")) {
         if (in != null) {
            this.load(new DataInputStream(new java.io.BufferedInputStream(new java.util.zip.GZIPInputStream(in))), biomes);
         }
      } catch (IOException | RuntimeException e) {
         Farland.LOG.warn("[farland] No woods known to begin with", e);
      }
   }

   void load(DataInputStream in, Registry<Biome> biomes) throws IOException {
      for (int i = 0; i < KINDS * 4; i++) {
         this.all.set(i, in.readInt());
      }

      int n = in.readInt();

      for (int i = 0; i < n; i++) {
         ResourceLocation id = ResourceLocation.parse(in.readUTF());
         AtomicIntegerArray of = new AtomicIntegerArray(KINDS * 4);
         for (int k = 0; k < KINDS * 4; k++) {
            of.set(k, in.readInt());
         }
         biomes.getHolder(id).ifPresent(b -> this.known.put(b, of));
      }
   }
}
