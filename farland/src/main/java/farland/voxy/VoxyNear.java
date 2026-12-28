package farland.voxy;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Voxy measures depth in 24 bits from 16 blocks on, which leaves steps of whole blocks far away: zoomed in on such land,
 * faces show through each other and get shadows that are not there. The first land in view is usually far away as well
 * then, so depth is measured from closer to it. Knows how high the land reaches, per 512 blocks.
 */
public final class VoxyNear {
	private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.near", "true"));
	private static final int LEVELS = 7;
	private static final int RAYS = 4;
	private static final Long2IntOpenHashMap[] TOPS = new Long2IntOpenHashMap[LEVELS];
	/** The same per 128 blocks: past a mountain there may be a view of what lies far behind it. */
	private static final Long2IntOpenHashMap FINE = new Long2IntOpenHashMap();
	/** What stands on far land may be this much higher than it is taken for. */
	private static final int MARGIN = 24;
	private static int highest = Integer.MIN_VALUE;
	/** Whether the land of earlier sessions is known too. */
	private static volatile boolean ready;
	static volatile float last = 16.0F;

	static {
		FINE.defaultReturnValue(Integer.MIN_VALUE);
		for (int i = 0; i < LEVELS; i++) {
			TOPS[i] = new Long2IntOpenHashMap();
			TOPS[i].defaultReturnValue(Integer.MIN_VALUE);
		}
	}

	private VoxyNear() {
	}

	static void clear() {
		synchronized (TOPS) {
			ready = false;
			highest = Integer.MIN_VALUE;
			FINE.clear();
			for (Long2IntOpenHashMap map : TOPS) {
				map.clear();
			}
		}
	}

	static void ready() {
		ready = true;
	}

	private static long key(int x, int z) {
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	/** Land up to {@code top} lies in the tile. */
	static void raise(int lvl, int tileX, int tileZ, int top) {
		int x = tileX >> 4 - lvl;
		int z = tileZ >> 4 - lvl;
		synchronized (TOPS) {
			highest = Math.max(highest, top);
			for (int i = 0; i < LEVELS; i++) {
				long key = key(x >> i, z >> i);
				if (TOPS[i].get(key) >= top) {
					break;
				}
				TOPS[i].put(key, top);
			}
		}
	}

	/** Land up to {@code top} lies within these 128 blocks. */
	static void raiseFine(int cellX, int cellZ, int top) {
		synchronized (TOPS) {
			long key = key(cellX, cellZ);
			if (FINE.get(key) < top) {
				FINE.put(key, top);
			}
		}
	}

	private static int fine(double x, double z, double r) {
		int top = Integer.MIN_VALUE;
		int x1 = (int) Math.floor((x + r) / 128.0);
		int z0 = (int) Math.floor((z - r) / 128.0);
		int z1 = (int) Math.floor((z + r) / 128.0);
		for (int cx = (int) Math.floor((x - r) / 128.0); cx <= x1; cx++) {
			for (int cz = z0; cz <= z1; cz++) {
				int here = FINE.get(key(cx, cz));
				top = Math.max(top, here == Integer.MIN_VALUE ? TOPS[0].get(key(cx >> 2, cz >> 2)) : here + MARGIN);
			}
		}
		return top;
	}

	private static int top(double x, double z, double r) {
		int lvl = 0;
		while (lvl < LEVELS - 1 && 512 << lvl < 2.0 * r) {
			lvl++;
		}
		double size = 512 << lvl;
		int x1 = (int) Math.floor((x + r) / size);
		int z0 = (int) Math.floor((z - r) / size);
		int z1 = (int) Math.floor((z + r) / size);
		int top = Integer.MIN_VALUE;
		for (int cx = (int) Math.floor((x - r) / size); cx <= x1; cx++) {
			for (int cz = z0; cz <= z1; cz++) {
				top = Math.max(top, TOPS[lvl].get(key(cx, cz)));
			}
		}
		return top;
	}

	/** Where depth may begin without cutting anything in view. */
	public static float near(float usual) {
		if (!ON || usual != 16.0F) {
			return usual;
		}
		float up = VoxyBridge.up();
		float across = VoxyBridge.across();
		if (up < 0.01F || across < 0.01F) {
			return usual;
		}
		Minecraft mc = Minecraft.getInstance();
		double from = usual;
		// closer than that the game draws the land itself; only for a narrow view, so that a gap never shows up close
		if (up > 4.0F) {
			from = Math.max(from, mc.options.getEffectiveRenderDistance() * 16.0 * 0.4);
		}
		if (ready) {
			Camera camera = mc.gameRenderer.getMainCamera();
			from = Math.max(from, 0.25 * first(camera.getPosition(), camera, 1.0 / across, 1.0 / up, from * 4.0));
			if (up > 4.0F) {
				from = Math.max(from, 0.6 * narrow(camera.getPosition(), camera, 1.0 / across, 1.0 / up));
			}
		}
		// in steps, as every change makes Voxy work out anew what is in view
		return last = (float) Math.max(usual, Math.pow(2.0, Math.floor(Math.log(from) / Math.log(2.0) * 2.0) / 2.0));
	}

	/** As below, for a narrow view: in smaller steps, and past what stands beside it. */
	private static double narrow(Vec3 eye, Camera camera, double wide, double high) {
		double best = 40000.0;
		if (VoxyCurve.radius() > 0.0F) {
			return 0.0;
		}
		double spread = Math.max(wide, high) / RAYS * 0.75;
		var look = camera.getLookVector();
		var up = camera.getUpVector();
		var left = camera.getLeftVector();
		synchronized (TOPS) {
			for (int i = -RAYS; i <= RAYS; i++) {
				for (int j = -RAYS; j <= RAYS; j++) {
					double a = wide * i / RAYS;
					double b = high * j / RAYS;
					double dx = look.x() + left.x() * a + up.x() * b;
					double dy = look.y() + left.y() * a + up.y() * b;
					double dz = look.z() + left.z() * a + up.z() * b;
					double d = 16.0;
					while (d < best) {
						double step = Math.max(48.0, d * 0.03);
						double low = eye.y + Math.min(dy * d, dy * (d + step)) - (d + step) * spread;
						if (low < highest + MARGIN) {
							double r = (d + step) * spread + step * 0.5;
							double x = eye.x + dx * (d + step * 0.5);
							double z = eye.z + dz * (d + step * 0.5);
							if (low < (r <= 512.0 ? fine(x, z, r) : top(x, z, r))) {
								best = d;
								break;
							}
						} else if (dy >= 0.0 && dy > spread) {
							break;
						}
						d += step;
					}
				}
			}
		}
		return best;
	}

	/** Distance along the view to the first land that may be in it. */
	private static double first(Vec3 eye, Camera camera, double wide, double high, double least) {
		double best = 40000.0;
		double radius = VoxyCurve.radius();
		double start = VoxyCurve.start();
		double spread = Math.max(wide, high) / RAYS * 1.5;
		var look = camera.getLookVector();
		var up = camera.getUpVector();
		var left = camera.getLeftVector();
		synchronized (TOPS) {
			for (int i = -RAYS; i <= RAYS; i++) {
				for (int j = -RAYS; j <= RAYS; j++) {
					double a = wide * i / RAYS;
					double b = high * j / RAYS;
					double dx = look.x() + left.x() * a + up.x() * b;
					double dy = look.y() + left.y() * a + up.y() * b;
					double dz = look.z() + left.z() * a + up.z() * b;
					double d = 16.0;
					while (d < best) {
						double step = d * 0.15;
						double r = d * spread + step;
						double level = Math.hypot(dx, dz) * d;
						if (radius > 0.0 && level > start) {
							// the bend draws land closer than it is
							double drop = radius - Math.sqrt(Math.max(0.0, radius * radius - (level - start) * (level - start)));
							r += drop;
						}
						double y = eye.y + dy * d - r;
						if (y < highest && y < top(eye.x + dx * d, eye.z + dz * d, r)) {
							best = d;
							break;
						}
						if (dy >= 0.0 && y > highest && radius <= 0.0 && dy > spread + 0.15) {
							break;
						}
						d += step;
					}
					if (best <= least) {
						return best;
					}
				}
			}
		}
		return best;
	}
}
