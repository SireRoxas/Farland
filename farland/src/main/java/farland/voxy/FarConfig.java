package farland.voxy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import farland.Farland;
import net.neoforged.fml.loading.FMLPaths;
import farland.LandTiles;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.util.Mth;

/**
 * Configuration for FreeTerraForged's native Voxy Overworld seedgen integration.
 * Stored under {@code config/freeterraforged/farland.json}.
 */
public final class FarConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	public static final String FILE_NAME = "farland.json";
	public static final String DEFAULT_DECORATION = "trees=true";

	public boolean enabled = true;
	/** Worker thread count; 0 selects automatically based on CPU cores and heap size. */
	public int threads = 0;
	/** Scales how far finer Voxy LOD layers reach (0.1 to 1.0). */
	public float detail = 1.0F;
	/** Finest LOD level to synthesize (0 = 1 block/voxel, 1 = 2 blocks/voxel, up to 4). */
	public int finestLevel = 0;
	/** How far land is made, in Voxy's own render distance units (512 blocks); 0: as far as Voxy shows it. */
	public int distance = 0;
	/** Whether caves that open to the surface are drawn in the distance. */
	public boolean caves = true;
	/** Biome border dither radius in blocks (0 to 32). */
	public int biomeBlend = LandTiles.DEFAULT_BIOME_BLEND;
	/** Whether to populate distant terrain with biome trees (real at LOD 0-2, canopy at LOD 3-4). */
	public boolean trees = true;

	public int resolvedThreadCount() {
		if (this.threads > 0) {
			return Mth.clamp(this.threads, 1, 16);
		}
		int cores = Runtime.getRuntime().availableProcessors();
		int byCores = Math.max(1, cores >= 12 ? cores * 3 / 4 : cores / 2);
		long maxHeapMiB = Math.max(512L, Runtime.getRuntime().maxMemory() / (1024L * 1024L));
		int byHeap = (int) Math.max(1L, maxHeapMiB / 1536L);
		return Mth.clamp(Math.min(byCores, byHeap), 1, 12);
	}

	public String decorationKey() {
		return "trees=" + this.trees + (this.caves ? "" : ",caves=false");
	}

	public FarConfig sanitized() {
		this.threads = Mth.clamp(this.threads, 0, 16);
		this.detail = Mth.clamp(this.detail, 0.1F, 1.0F);
		this.finestLevel = Mth.clamp(this.finestLevel, 0, LandTiles.LEVELS - 1);
		this.distance = Mth.clamp(this.distance, 0, 128);
		this.biomeBlend = Mth.clamp(this.biomeBlend, 0, LandTiles.MAX_BIOME_BLEND);
		return this;
	}

	public static FarConfig load() {
		Path path = FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
		if (!Files.exists(path)) {
			FarConfig defaults = new FarConfig().sanitized();
			defaults.save();
			return defaults;
		}
		try {
			FarConfig loaded = GSON.fromJson(Files.readString(path), FarConfig.class);
			return (loaded == null ? new FarConfig() : loaded).sanitized();
		} catch (Exception e) {
			Farland.LOG.warn("[farland] Failed to read {}, using defaults: {}", path, e.getMessage());
			return new FarConfig().sanitized();
		}
	}

	public void save() {
		Path path = FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
		try {
			Files.createDirectories(path.getParent());
			Files.writeString(path, GSON.toJson(this));
		} catch (IOException e) {
			Farland.LOG.warn("[farland] Failed to write {}: {}", path, e.getMessage());
		}
	}
}
