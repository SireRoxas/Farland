package farland.voxy;

import farland.Farland;
import farland.Land;
import java.nio.file.Path;
import me.cortex.voxy.client.VoxyClientInstance;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.commonImpl.VoxyCommon;
import me.cortex.voxy.commonImpl.WorldIdentifier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Singleplayer Overworld Voxy backend for FreeTerraForged.
 * Only loaded by {@link VoxyBridge} when Voxy is present on the runtime classpath.
 */
final class VoxyBackend {
	private static final int SAVE_INTERVAL_TICKS = 20 * 60;

	private static FarConfig config;
	private static @Nullable VoxySession session;
	private static @Nullable ClientLevel sessionLevel;
	private static int ticks;

	private VoxyBackend() {
	}

	static void initialize() {
		config = FarConfig.load();
	}

	static void tick(Minecraft mc) {
		if (config == null) {
			config = FarConfig.load();
		}
		ClientLevel level = mc.level;
		if (level != sessionLevel) {
			stop();
			if (level != null && config.enabled) {
				tryStart(mc, level);
			}
		} else if (level != null && config.enabled && session == null) {
			// Retry lazily until integrated server and Voxy client instance finish initializing.
			if (ticks % 20 == 0) {
				tryStart(mc, level);
			}
		}

		VoxySession current = session;
		ticks++;
		if (current == null || mc.gameRenderer == null || mc.gameRenderer.getMainCamera() == null) {
			return;
		}
		net.minecraft.client.Camera camera = mc.gameRenderer.getMainCamera();
		Vec3 pos = camera.getPosition();
		org.joml.Vector3f look = camera.getLookVector();
		double lookX = look.x();
		double lookZ = look.z();
		double lookLen = Math.hypot(lookX, lookZ);
		if (lookLen > 1e-4) {
			lookX /= lookLen;
			lookZ /= lookLen;
		} else {
			lookX = 0.0;
			lookZ = 0.0;
		}
		int fov = Math.max(30, mc.options.fov().get());
		float zoom = (float) (VoxyBridge.up() * Math.tan(Math.toRadians(fov) / 2.0));
		if (ticks % 5 == 0) {
			current.look(zoom, VoxyBridge.up(), VoxyBridge.across(), pos, new org.joml.Vector3f(look),
					new org.joml.Vector3f(camera.getUpVector()), new org.joml.Vector3f(camera.getLeftVector()),
					() -> VoxyDetailRule.splits(mc, config, VoxyBridge.up()));
		}
		current.tick(pos.x, pos.z, lookX, lookZ, fov, () -> VoxyDetailRule.current(mc, config));
		if (ticks % SAVE_INTERVAL_TICKS == 0) {
			current.saveSoon();
		}
	}

	private static void tryStart(Minecraft mc, ClientLevel level) {
		// Scope: singleplayer FTF Overworld only.
		if (!Level.OVERWORLD.equals(level.dimension()) || level.dimensionType().hasCeiling()) {
			sessionLevel = level;
			return;
		}
		MinecraftServer integratedServer = mc.getSingleplayerServer();
		if (integratedServer == null) {
			sessionLevel = level;
			return;
		}
		if (!(VoxyCommon.getInstance() instanceof VoxyClientInstance voxy)) {
			sessionLevel = null;
			return;
		}
		ServerLevel serverOverworld = integratedServer.getLevel(Level.OVERWORLD);
		if (serverOverworld == null) {
			sessionLevel = null;
			return;
		}
		Land view = Land.ofOverworld(serverOverworld);
		if (view == null) {
			// Non-FTF Overworld (or not yet bound); do not interfere.
			sessionLevel = level;
			return;
		}
		view.openCaves = config.caves;
		WorldIdentifier id = WorldIdentifier.of(level);
		WorldEngine engine = id == null ? null : id.getOrCreateEngine();
		if (engine == null || !engine.isLive()) {
			sessionLevel = null;
			return;
		}
		Path doneFile = voxy.getStorageBasePath().resolve(id.getWorldId()).resolve(Voxys.NEO ? "farland-done.bin" : "farland-done-voxy.bin");
		sessionLevel = level;
		session = new VoxySession(view, engine, doneFile, config, voxy.savingServiceRateLimiter);
		Farland.LOG.info(
				"[farland] Drawing the distant land ({} threads, trees={}, biomeBlend={}).",
				config.resolvedThreadCount(),
				config.trees,
				config.biomeBlend
		);
	}

	static void stop() {
		VoxySession current = session;
		session = null;
		sessionLevel = null;
		if (current != null) {
			current.stop();
		}
	}

	static FarConfig config() {
		if (config == null) {
			config = FarConfig.load();
		}
		return config;
	}

	/** After its settings changed. */
	static void restart() {
		config().sanitized().save();
		stop();
	}

	static boolean isEnabled() {
		if (config == null) {
			config = FarConfig.load();
		}
		return config.enabled;
	}

	static String setEnabled(boolean enabled) {
		if (config == null) {
			config = FarConfig.load();
		}
		config.enabled = enabled;
		config.save();
		if (!enabled) {
			stop();
			return "Farland disabled.";
		}
		if (session != null) {
			session.replan();
		} else {
			sessionLevel = null; // triggers start on next client tick if in FTF Overworld
		}
		return "Farland enabled.";
	}

	static String status() {
		VoxySession current = session;
		if (current == null) {
			return isEnabled()
					? "Farland: idle (requires singleplayer FreeTerraForged Overworld)."
					: "Farland: disabled.";
		}
		return "Farland: " + current.status();
	}

	static String regen() {
		VoxySession current = session;
		if (current == null) {
			return "Farland is not running in this dimension.";
		}
		current.forget();
		return "Farland: regenerating distant Overworld tiles in range.";
	}
}
