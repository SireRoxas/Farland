package farland.voxy;

import com.google.gson.annotations.SerializedName;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import farland.Farland;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.util.Mth;

public final class FarConfig {
   private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
   public static final String FILE_NAME = "farland.json";
   public static final String DEFAULT_DECORATION = "trees=true";
   /** One more whenever land is made in another way, so that worlds drawn before are drawn again. */
   private static final int LOOK = 8;
   public boolean enabled = true;
   public int threads = 0;
   public float detail = 1.0F;
   public int[] reach = new int[]{100, 100, 100, 100};
   public int finestLevel = 0;
   public int distance = 0;
   public boolean caves = true;
   /** Blocks. Another name in the file than it had: there it was saved as 0 when it did nothing. */
   @SerializedName("borders")
   public int biomeBlend = 8;
   public boolean trees = true;

   public double[] reaches() {
      double[] out = new double[this.reach.length + 1];

      for (int i = 0; i < this.reach.length; i++) {
         out[i] = Math.max((double)this.reach[i] / 100.0, i == 0 ? 0.0 : out[i - 1] / 2.0);
      }

      out[this.reach.length] = 1.0;
      return out;
   }

   public int resolvedThreadCount() {
      if (this.threads > 0) {
         return Mth.clamp(this.threads, 1, 16);
      } else {
         int cores = Runtime.getRuntime().availableProcessors();
         int byCores = Math.max(1, cores >= 12 ? cores * 3 / 4 : cores / 2);
         long maxHeapMiB = Math.max(512L, Runtime.getRuntime().maxMemory() / 1048576L);
         int byHeap = (int)Math.max(1L, maxHeapMiB / 1536L);
         return Mth.clamp(Math.min(byCores, byHeap), 1, 12);
      }
   }

   public String decorationKey() {
      return "trees=" + this.trees + (this.caves ? "" : ",caves=false") + ",look=" + LOOK + ",borders=" + this.biomeBlend;
   }

   public FarConfig sanitized() {
      this.threads = Mth.clamp(this.threads, 0, 16);
      this.detail = Mth.clamp(this.detail, 0.1F, 1.0F);
      if (this.reach == null || this.reach.length != 4) {
         this.reach = new int[]{100, 100, 100, 100};
      }

      for (int i = 0; i < this.reach.length; i++) {
         this.reach[i] = Mth.clamp(this.reach[i], 25, 400);
      }

      this.finestLevel = Mth.clamp(this.finestLevel, 0, 4);
      this.distance = Mth.clamp(this.distance, 0, 128);
      this.biomeBlend = Mth.clamp(this.biomeBlend, 0, 32);
      return this;
   }

   public static FarConfig load() {
      Path path = farland.Loader.config().resolve("farland.json");
      if (!Files.exists(path)) {
         FarConfig defaults = new FarConfig().sanitized();
         defaults.save();
         return defaults;
      } else {
         try {
            FarConfig loaded = (FarConfig)GSON.fromJson(Files.readString(path), FarConfig.class);
            return (loaded == null ? new FarConfig() : loaded).sanitized();
         } catch (Exception var2) {
            Farland.LOG.warn("[farland] Failed to read {}, using defaults: {}", path, var2.getMessage());
            return new FarConfig().sanitized();
         }
      }
   }

   public void save() {
      Path path = farland.Loader.config().resolve("farland.json");

      try {
         Files.createDirectories(path.getParent());
         Files.writeString(path, GSON.toJson(this));
      } catch (IOException var3) {
         Farland.LOG.warn("[farland] Failed to write {}: {}", path, var3.getMessage());
      }
   }
}
