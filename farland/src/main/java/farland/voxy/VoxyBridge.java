package farland.voxy;

import farland.Farland;
import net.minecraft.client.Minecraft;

/**
 * Voxy-free client facade called by Fabric and NeoForge entrypoints and commands.
 * Never loads any {@code me.cortex.voxy.*} class unless Voxy is actually present on the runtime classpath.
 */
public final class VoxyBridge {
	private static final boolean VOXY_PRESENT = detectVoxy();
	private static boolean initialized;

	private VoxyBridge() {
	}

	private static boolean detectVoxy() {
		try {
			Class.forName("me.cortex.voxy.common.world.WorldEngine", false, VoxyBridge.class.getClassLoader());
			return true;
		} catch (ClassNotFoundException | LinkageError ignored) {
			return false;
		}
	}

	public static boolean isVoxyPresent() {
		return VOXY_PRESENT;
	}

	public static void initializeClient() {
		if (!VOXY_PRESENT || initialized) {
			return;
		}
		initialized = true;
		VoxyBackend.initialize();
		Farland.LOG.info("[farland] Ready (singleplayer Overworld).");
	}

	public static void onClientTick(Minecraft mc) {
		if (!VOXY_PRESENT) {
			return;
		}
		if (!initialized) {
			initializeClient();
		}
		VoxyBackend.tick(mc);
	}

	/** How the world is drawn right now: zoomed in, its second diagonal number grows. */
	private static volatile float up;
	private static volatile float across;

	public static void onProjection(org.joml.Matrix4f projection) {
		up = Math.abs(projection.m11());
		across = Math.abs(projection.m00());
	}

	static float up() {
		return up;
	}

	static float across() {
		return across;
	}

	public static void onDisconnect() {
		if (!VOXY_PRESENT || !initialized) {
			return;
		}
		VoxyBackend.stop();
	}

	public static String status() {
		if (!VOXY_PRESENT) {
			return "Voxy is not installed.";
		}
		if (!initialized) {
			initializeClient();
		}
		return VoxyBackend.status();
	}

	public static String regen() {
		if (!VOXY_PRESENT) {
			return "Voxy is not installed.";
		}
		if (!initialized) {
			initializeClient();
		}
		return VoxyBackend.regen();
	}

	public static String setEnabled(boolean enabled) {
		if (!VOXY_PRESENT) {
			return "Voxy is not installed.";
		}
		if (!initialized) {
			initializeClient();
		}
		return VoxyBackend.setEnabled(enabled);
	}

	public static String toggle() {
		if (!VOXY_PRESENT) {
			return "Voxy is not installed.";
		}
		if (!initialized) {
			initializeClient();
		}
		return VoxyBackend.setEnabled(!VoxyBackend.isEnabled());
	}
}
