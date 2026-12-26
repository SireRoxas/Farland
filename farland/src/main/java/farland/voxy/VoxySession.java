package farland.voxy;

import farland.Farland;
import farland.LandTiles;
import farland.Land;
import farland.LodTile;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.PriorityBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import me.cortex.voxy.common.world.WorldEngine;

/**
 * Coordinates background FTF Overworld LOD tile generation for a single Voxy {@link WorldEngine}:
 * plans 2x2 tile groups fanning out nearest-first at the LOD level Voxy draws, writes them under
 * Voxy's save-queue rate limiter, and persists completed group keys next to Voxy's world database.
 */
public final class VoxySession {
	private static final int FILE_VERSION = 15;
	private static final int REPLAN_DISTANCE = 64;
	private static final int RULE_CHECK_INTERVAL_TICKS = 40;
	/** Cosine of ~15 degrees: reprioritize queue when player turns beyond this angle. */
	private static final double TURN_REPRIORITIZE_DOT = 0.966;
	/** Immediate omnidirectional radius (blocks) around player always kept at 1.0x weight. */
	private static final double NEAR_OMNI_RADIUS = 192.0;
	/** Distance penalty slope outside the player's horizontal FOV cone (1.0x inside, ~3.25x behind). */
	private static final double BEHIND_WEIGHT = 1.5;
	/**
	 * Geometric radial lead (blocks) per LOD level calibrated to the 1-Lipschitz FOV-weighted metric:
	 * {@code LEVEL_LEAD[lvl] - LEVEL_LEAD[lvl + 1] >= 2.30 * groupSpan(lvl)}.
	 * Guarantees every coarse parent (LOD 4 -> 3 -> 2 -> 1) strictly precedes its finer children at every
	 * angle and distance, while launching full-detail LOD 0 inside the player's FOV after only ~26 coarse groups.
	 */
	public static final long[] LEVEL_LEAD = {2560L, 2380L, 2040L, 1360L, -2500L};

	public record Job(int lvl, int groupX, int groupZ, long priority) implements Comparable<Job> {
		@Override
		public int compareTo(Job other) {
			return Long.compare(this.priority, other.priority);
		}
	}

	private final Land view;
	private final WorldEngine engine;
	private final long seed;
	private final Path doneFile;
	private final Path decorationFile;
	private final String decorationKey;
	private final BooleanSupplier canWrite;
	private final int biomeBlend;
	private final boolean trees;
	private final VoxyLodTree.RealChunks real;

	private boolean realUnknown = true;
	private final LongSet done = new LongOpenHashSet();
	private final LongSet inFlight = new LongOpenHashSet();
	private final PriorityBlockingQueue<Job> queue = new PriorityBlockingQueue<>();
	private final List<Thread> workers = new ArrayList<>();
	private final AtomicInteger busy = new AtomicInteger();
	private final AtomicLong tilesDone = new AtomicLong();
	private final AtomicLong chunksDone = new AtomicLong();
	private final AtomicLong failedGroups = new AtomicLong();
	private final AtomicLong generateNanos = new AtomicLong();
	private final AtomicLong waitingNanos = new AtomicLong();
	private final AtomicLong writeNanos = new AtomicLong();
	private final long startedAt = System.nanoTime();
	private volatile boolean stopped;
	private boolean dirty;
	private double planX = Double.NaN;
	private double planZ = Double.NaN;
	private double planLookX = 0.0;
	private double planLookZ = 0.0;
	private double planCosHalfCone = 0.5;
	private int[] lastReach;
	private int tickCount;

	private final ExecutorService housekeeping = Executors.newSingleThreadExecutor(task -> {
		Thread t = new Thread(task, "farland-plan");
		t.setDaemon(true);
		return t;
	});
	private final AtomicBoolean planning = new AtomicBoolean();

	VoxySession(
			Land view,
			WorldEngine engine,
			Path doneFile,
			FarConfig config,
			BooleanSupplier canWrite
	) {
		this.view = view;
		this.engine = engine;
		VoxyNear.clear();
		VoxyReal.start(engine, k -> {
			synchronized (this.done) {
				return this.done.contains(key(0, (int) (k >> 32) >> 1, (int) k >> 1));
			}
		});
		this.seed = view.seed;
		this.doneFile = doneFile;
		this.decorationFile = doneFile.resolveSibling("farland-decoration.txt");
		this.decorationKey = config.decorationKey();
		this.canWrite = canWrite;
		this.biomeBlend = config.biomeBlend;
		this.trees = config.trees;
		this.engine.acquireRef();
		this.real = VoxyLodTree.registerSeedgenEngine(engine);
		this.loadDone();
		this.checkDecoration();

		int threadCount = config.resolvedThreadCount();
		for (int i = 0; i < threadCount; i++) {
			Thread thread = new Thread(this::work, "farland-" + i);
			thread.setDaemon(true);
			thread.setPriority(Thread.MIN_PRIORITY);
			this.workers.add(thread);
			thread.start();
		}
	}

	void tick(
			double x,
			double z,
			double lookX,
			double lookZ,
			int fovDegrees,
			Supplier<VoxyDetailRule> ruleSupplier
	) {
		this.tickCount++;
		boolean moved = Double.isNaN(this.planX)
				|| Math.abs(x - this.planX) > REPLAN_DISTANCE
				|| Math.abs(z - this.planZ) > REPLAN_DISTANCE;
		boolean hasLook = lookX != 0.0 || lookZ != 0.0;
		boolean hasPlanLook = this.planLookX != 0.0 || this.planLookZ != 0.0;
		boolean turned = !moved && hasLook && !this.queue.isEmpty()
				&& (!hasPlanLook || (lookX * this.planLookX + lookZ * this.planLookZ) < TURN_REPRIORITIZE_DOT);
		VoxyDetailRule current = null;
		boolean ruleChanged = false;
		if (moved || this.tickCount % RULE_CHECK_INTERVAL_TICKS == 0) {
			current = ruleSupplier.get();
			ruleChanged = !Arrays.equals(current.reach(), this.lastReach);
		}
		if ((!moved && !ruleChanged && !turned) || !this.planning.compareAndSet(false, true)) {
			return;
		}
		double cosHalfCone = cosHalfConeForFov(fovDegrees);
		this.planLookX = lookX;
		this.planLookZ = lookZ;
		this.planCosHalfCone = cosHalfCone;
		if (moved || ruleChanged) {
			this.planX = x;
			this.planZ = z;
			this.lastReach = current.reach().clone();
			this.shown = current.shown();
			VoxyDetailRule plannedRule = current;
			this.housekeep(() -> {
				try {
					this.plan((int) x, (int) z, lookX, lookZ, cosHalfCone, plannedRule);
				} catch (Throwable t) {
					Farland.LOG.error("[farland] Failed to plan LOD jobs", t);
					if (t instanceof VirtualMachineError err) {
						throw err;
					}
				} finally {
					this.planning.set(false);
				}
			});
		} else {
			int px = (int) x;
			int pz = (int) z;
			this.housekeep(() -> {
				try {
					this.reprioritizeQueue(px, pz, lookX, lookZ, cosHalfCone);
				} catch (Throwable t) {
					Farland.LOG.error("[farland] Failed to reprioritize LOD jobs", t);
					if (t instanceof VirtualMachineError err) {
						throw err;
					}
				} finally {
					this.planning.set(false);
				}
			});
		}
	}

	private static double cosHalfConeForFov(double fovDegrees) {
		double halfConeDeg = Math.max(35.0, Math.min(80.0, fovDegrees * 0.65 + 15.0));
		return Math.cos(Math.toRadians(halfConeDeg));
	}

	void saveSoon() {
		this.housekeep(this::saveIfDirty);
	}

	void replan() {
		this.planX = Double.NaN;
	}

	void forget() {
		synchronized (this.done) {
			this.done.clear();
			this.rough.clear();
			this.dirty = true;
		}
		this.planX = Double.NaN;
	}

	private void housekeep(Runnable task) {
		try {
			this.housekeeping.execute(task);
		} catch (RejectedExecutionException ignored) {
		}
	}

	private boolean checked;

	/** After a crash Voxy can lack tiles that were ticked off here already: they are drawn again. */
	private void checkDone() {
		long[] keys;
		synchronized (this.done) {
			keys = this.done.toLongArray();
		}
		int lost = 0;
		int low = Math.floorDiv(this.view.minY, 32);
		int high = Math.floorDiv(this.view.minY + this.view.height - 1, 32);
		for (long k : keys) {
			if (this.stopped) {
				return;
			}
			int lvl = (int) (k >>> 60);
			int gx = (int) (((k >>> 30) & 0x3FFFFFFL) << 6) >> 6;
			int gz = (int) ((k & 0x3FFFFFFL) << 6) >> 6;
			boolean whole = true;
			if (lvl == 4) {
				this.tops(gx * 2, gz * 2);
				this.tops(gx * 2 + 1, gz * 2);
				this.tops(gx * 2, gz * 2 + 1);
				this.tops(gx * 2 + 1, gz * 2 + 1);
			}
			for (int i = 0; whole && i < 4; i++) {
				boolean any = false;
				for (int sy = low >> lvl; !any && sy <= high >> lvl; sy++) {
					me.cortex.voxy.common.world.WorldSection section = this.engine.acquireIfExists(lvl, gx * 2 + (i & 1), sy, gz * 2 + (i >> 1));
					if (section != null) {
						any = VoxyLodTree.hasBlocks(section.materialize());
						section.release();
					}
				}
				whole = any;
			}
			if (!whole) {
				lost++;
				synchronized (this.done) {
					this.done.remove(k);
					this.dirty = true;
				}
			}
		}
		if (lost > 0) {
			Farland.LOG.info("[farland] {} of {} groups of tiles were not saved last time and are drawn again.", lost, keys.length);
		}
	}

	private void tops(int tileX, int tileZ) {
		int low = Math.floorDiv(this.view.minY, 32) >> 4;
		for (int sy = Math.floorDiv(this.view.minY + this.view.height - 1, 32) >> 4; sy >= low; sy--) {
			me.cortex.voxy.common.world.WorldSection section = this.engine.acquireIfExists(4, tileX, sy, tileZ);
			if (section == null) {
				continue;
			}
			long[] data = section.materialize();
			int at = data.length - 1;
			while (at >= 0 && me.cortex.voxy.common.world.other.Mapper.isAir(data[at])) {
				at--;
			}
			section.release();
			if (at >= 0) {
				VoxyNear.raise(4, tileX, tileZ, sy * 512 + ((at >> 10) + 1) * 16);
				return;
			}
		}
	}

	private void plan(int x, int z, double lookX, double lookZ, double cosHalfCone, VoxyDetailRule rule) {
		if (!this.checked) {
			this.checked = true;
			this.checkDone();
			VoxyNear.ready();
		}
		if (this.realUnknown) {
			this.realUnknown = false;
			int known = this.adopt();
			this.real.complete = true;
			if (known > 0) {
				Farland.LOG.info("[farland] {} explored chunks in Voxy are kept.", known);
			}
			synchronized (this.done) {
				this.dirty = true;
			}
		}

		List<Job> jobs;
		synchronized (this.done) {
			jobs = this.later(planJobs(x, z, lookX, lookZ, cosHalfCone, rule, this.done, this.inFlight));
		}
		// jobs is already sorted nearest/FOV-first BEFORE touching the blocking queue so waking workers
		// always pop the highest-priority visible job first.
		this.queue.clear();
		this.queue.addAll(jobs);
		this.queue.addAll(this.zoomed);
	}

	/**
	 * Voxy may hold real chunks from before this session watched it. Those are the ones that exist on disk and have
	 * blocks in Voxy: they are written down, all else in there may be drawn over.
	 */
	private int adopt() {
		Path region = net.minecraft.world.level.dimension.DimensionType.getStorageFolder(
				this.view.level.dimension(), this.view.level.getServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT)).resolve("region");
		int found = 0;
		try (java.nio.file.DirectoryStream<Path> files = Files.newDirectoryStream(region, "r.*.*.mca")) {
			for (Path file : files) {
				String[] name = file.getFileName().toString().split("\\.");
				int rx = Integer.parseInt(name[1]);
				int rz = Integer.parseInt(name[2]);
				byte[] head;
				try (java.io.InputStream in = Files.newInputStream(file)) {
					head = in.readNBytes(4096);
				}
				for (int i = 0; i < head.length / 4 && !this.stopped; i++) {
					if ((head[i * 4] | head[i * 4 + 1] | head[i * 4 + 2] | head[i * 4 + 3]) != 0
							&& this.adopt((rx << 5) + (i & 31), (rz << 5) + (i >> 5))) {
						found++;
					}
				}
			}
		} catch (IOException | RuntimeException e) {
			Farland.LOG.debug("[farland] no explored chunks read", e);
		}
		return found;
	}

	private boolean adopt(int cx, int cz) {
		boolean any = false;
		int low = this.view.minY >> 4;
		int high = low + (this.view.height >> 4);
		for (int sy = low >> 1; sy <= high >> 1; sy++) {
			me.cortex.voxy.common.world.WorldSection section = this.engine.acquireIfExists(0, cx >> 1, sy, cz >> 1);
			if (section == null) {
				continue;
			}
			try {
				long[] raw = section.materialize();
				for (int half = 0; half < 2; half++) {
					if (hasBlocks(raw, (cx & 1) << 4, half << 4, (cz & 1) << 4)) {
						this.real.addSection(cx, sy * 2 + half, cz);
						any = true;
					}
				}
			} finally {
				section.release();
			}
		}
		return any;
	}

	private static boolean hasBlocks(long[] raw, int x0, int y0, int z0) {
		for (int y = y0; y < y0 + 16; y++) {
			for (int z = z0; z < z0 + 16; z++) {
				for (int x = x0; x < x0 + 16; x++) {
					if (!me.cortex.voxy.common.world.other.Mapper.isAir(raw[y << 10 | z << 5 | x])) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private static final int MOST_ZOOMED = 1500;
	private final AtomicBoolean looking = new AtomicBoolean();
	private volatile List<Job> zoomed = List.of();
	private org.joml.Vector3f lookedAt = new org.joml.Vector3f();
	private double lookedX;
	private double lookedY;
	private double lookedZ;
	private float lookedUp;

	/**
	 * Zoomed in, Voxy splits what is looked at as finely as if it were near. The land there is made just as fine, first of
	 * all: in the middle of the view first, coarse before fine.
	 */
	void look(float zoom, float up, float across, net.minecraft.world.phys.Vec3 eye, org.joml.Vector3f look,
			org.joml.Vector3f top, org.joml.Vector3f left, Supplier<double[]> rule) {
		if (zoom < 1.4F || up <= 0.0F || across <= 0.0F) {
			VoxyReal.want(new long[0]);
			if (!this.zoomed.isEmpty()) {
				this.zoomed = List.of();
				this.lookedUp = 0.0F;
				this.replan();
			}
			return;
		}
		boolean same = Math.abs(up / Math.max(0.001F, this.lookedUp) - 1.0F) < 0.1F
				&& look.angle(this.lookedAt) < 0.15F / up
				&& eye.distanceToSqr(this.lookedX, this.lookedY, this.lookedZ) < 32.0 * 32.0;
		if (same || !this.looking.compareAndSet(false, true)) {
			return;
		}
		this.lookedUp = up;
		this.lookedAt = look;
		this.lookedX = eye.x;
		this.lookedY = eye.y;
		this.lookedZ = eye.z;
		double[] splits = rule.get();
		this.radius = VoxyCurve.radius();
		this.bendFrom = VoxyCurve.start();
		this.housekeep(() -> {
			try {
				this.zoomIn(up, across, eye, look, top, left, splits);
			} catch (RuntimeException | LinkageError e) {
				Farland.LOG.error("[farland] Zooming in failed", e);
			} finally {
				this.looking.set(false);
			}
		});
	}

	private volatile double radius;
	private volatile double bendFrom;

	/** Where a place this far away and this high on the bent world is on the flat one. */
	private double[] flat(net.minecraft.world.phys.Vec3 eye, double away, double y) {
		double r = this.radius;
		if (r <= 0.0 || away <= this.bendFrom) {
			return new double[]{away, y};
		}
		double base = Math.floor(eye.y / 32.0) * 32.0;
		double up = r + y - base;
		double local = Math.hypot(away - this.bendFrom, up);
		return new double[]{this.bendFrom + Math.atan2(away - this.bendFrom, up) * local, local - r + base};
	}

	/** Where a place this far away and this high on the flat world is drawn. */
	private double[] bent(net.minecraft.world.phys.Vec3 eye, double away, double y) {
		double r = this.radius;
		if (r <= 0.0 || away <= this.bendFrom) {
			return new double[]{away, y};
		}
		double base = Math.floor(eye.y / 32.0) * 32.0;
		double local = Math.max(1.0, r + y - base);
		double turn = (away - this.bendFrom) / local;
		return new double[]{this.bendFrom + Math.sin(turn) * local, y + (Math.cos(turn) - 1.0) * local};
	}

	/** How far along the look the ground is, or how far it is drawn. */
	private double ground(net.minecraft.world.phys.Vec3 eye, org.joml.Vector3f look, double far) {
		double d = 16.0;
		double before = Double.MAX_VALUE;
		while (d < far) {
			// back from the bent world to the flat one the land is made in
			double h = Math.hypot(look.x(), look.z()) * d;
			double[] flat = this.flat(eye, h, eye.y + look.y() * d);
			double y = flat[1];
			double wide = h < 1.0E-3 ? 0.0 : flat[0] / h;
			if (y > this.view.minY + this.view.height && y > before) {
				return -1.0;
			}
			before = y;
			double over = y - this.view.ground((int) (eye.x + look.x() * d * wide), (int) (eye.z + look.z() * d * wide));
			if (over <= 0.0) {
				return d;
			}
			d += Math.max(d * 0.004 + 4.0, over * 0.4);
		}
		return -1.0;
	}

	private void zoomIn(float up, float across, net.minecraft.world.phys.Vec3 eye, org.joml.Vector3f look,
			org.joml.Vector3f top, org.joml.Vector3f left, double[] splits) {
		double far = splits[WorldEngine.MAX_LOD_LAYER - 1];
		double hit = this.ground(eye, look, far);
		org.joml.Vector3f aim = look;
		// over a ridge the middle of the view is sky already
		for (int i = 1; hit < 0.0 && i <= 4; i++) {
			aim = new org.joml.Vector3f(top).mul(-0.24F * i / up).add(look).normalize();
			hit = this.ground(eye, aim, far);
		}
		if (hit < 0.0) {
			this.queue.removeAll(new java.util.HashSet<>(this.zoomed));
			this.zoomed = List.of();
			VoxyReal.want(new long[0]);
			return;
		}
		double level = Math.hypot(aim.x(), aim.z()) * hit;
		double[] flat = this.flat(eye, level, eye.y + aim.y() * hit);
		double wide = level < 1.0E-3 ? hit : hit * flat[0] / level;
		double hx = eye.x + aim.x() * wide;
		double hy = Math.min(flat[1], this.view.minY + this.view.height);
		double hz = eye.z + aim.z() * wide;
		List<Job> jobs = new ArrayList<>();
		List<Job> real = new ArrayList<>();
		double clear = splits[WorldEngine.MAX_LOD_LAYER + 1];
		synchronized (this.done) {
			for (int lvl = WorldEngine.MAX_LOD_LAYER - 1; lvl >= 0; lvl--) {
				if (splits[lvl] <= 0.0) {
					continue;
				}
				int span = 2 * LodTile.SIZE << lvl;
				int cx = Math.floorDiv((int) hx, span);
				int cz = Math.floorDiv((int) hz, span);
				// low over the ground the view reaches far behind the place it hits
				int r = (int) Math.min(48.0, hit * 1.5 / Math.min(up, across) / span + 2.0);
				List<Job> here = new ArrayList<>();
				for (int gz = cz - r; gz <= cz + r; gz++) {
					for (int gx = cx - r; gx <= cx + r; gx++) {
						double dx = (gx + 0.5) * span - eye.x;
						double dz = (gz + 0.5) * span - eye.z;
						double off = Math.hypot(dx - (hx - eye.x), dz - (hz - eye.z)) / span;
						double away = Math.hypot(dx, dz);
						double[] drawn = this.bent(eye, away, hy);
						double dy = drawn[1] - eye.y;
						if (away > 1.0E-3) {
							dx *= drawn[0] / away;
							dz *= drawn[0] / away;
						}
						double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
						double ahead = dx * look.x() + dy * look.y() + dz * look.z();
						double round = span * 0.75;
						if (dist - round > splits[lvl] || ahead + round <= 0.0) {
							continue;
						}
						double side = Math.abs(dx * left.x() + dy * left.y() + dz * left.z());
						double above = Math.abs(dx * top.x() + dy * top.y() + dz * top.z());
						// mountains and valleys stand over and under the height that was hit
						double depth = Math.max(ahead, 1.0);
						if (side > depth / across + round || above > depth / up + round + 160.0) {
							continue;
						}
						if (lvl == 0 && dist - round < clear) {
							real.add(new Job(0, gx, gz, (long) (off * 64.0)));
						}
						long key = key(lvl, gx, gz);
						if (this.done.contains(key) || this.inFlight.contains(key)) {
							continue;
						}
						here.add(new Job(lvl, gx, gz, Long.MIN_VALUE / 2 + ((long) (WorldEngine.MAX_LOD_LAYER - lvl) << 24) + (long) (off * 64.0)));
					}
				}
				here.sort(null);
				jobs.addAll(here.subList(0, Math.min(here.size(), MOST_ZOOMED)));
			}
		}
		real.sort(null);
		long[] tiles = new long[Math.min(real.size() * 4, VoxyReal.MOST)];
		for (int i = 0; i < tiles.length; i++) {
			Job job = real.get(i >> 2);
			tiles[i] = VoxyReal.key(job.groupX() * 2 + (i & 1), job.groupZ() * 2 + (i >> 1 & 1));
		}
		VoxyReal.want(tiles);
		List<Job> before = this.zoomed;
		this.zoomed = jobs;
		this.queue.removeAll(new java.util.HashSet<>(before));
		this.queue.addAll(jobs);
	}

	private void reprioritizeQueue(int x, int z, double lookX, double lookZ, double cosHalfCone) {
		List<Job> drained = new ArrayList<>(this.queue.size());
		this.queue.drainTo(drained);
		if (drained.isEmpty()) {
			return;
		}
		boolean directional = lookX != 0.0 || lookZ != 0.0;
		List<Job> rescored = new ArrayList<>(drained.size());
		for (Job job : drained) {
			if (job.priority < 0L) {
				rescored.add(job);
				continue;
			}
			int groupSpan = 2 * LodTile.SIZE << job.lvl;
			long dx = (long) job.groupX * groupSpan + (groupSpan / 2L) - x;
			long dz = (long) job.groupZ * groupSpan + (groupSpan / 2L) - z;
			double centerDist = Math.hypot(dx, dz);
			long priority = computePriority(job.lvl, dx, dz, centerDist, lookX, lookZ, cosHalfCone, directional);
			rescored.add(new Job(job.lvl, job.groupX, job.groupZ, priority));
		}
		rescored.sort(null);
		this.queue.addAll(this.later(rescored));
	}

	public static List<Job> planJobs(int x, int z, VoxyDetailRule rule, LongSet done, LongSet inFlight) {
		return planJobs(x, z, 0.0, 0.0, 0.5, rule, done, inFlight);
	}

	public static List<Job> planJobs(
			int x,
			int z,
			double lookX,
			double lookZ,
			double cosHalfCone,
			VoxyDetailRule rule,
			LongSet done,
			LongSet inFlight
	) {
		List<Job> jobs = new ArrayList<>();
		int[] reach = rule.reach();
		boolean directional = lookX != 0.0 || lookZ != 0.0;
		for (int lvl = WorldEngine.MAX_LOD_LAYER; lvl >= 0; lvl--) {
			int radius = reach[lvl];
			if (radius <= 0) {
				continue;
			}
			int groupSpan = 2 * LodTile.SIZE << lvl;
			int min = Math.floorDiv(-radius, groupSpan) - 1;
			int max = Math.floorDiv(radius, groupSpan) + 1;
			int cx = Math.floorDiv(x, groupSpan);
			int cz = Math.floorDiv(z, groupSpan);
			for (int gz = cz + min; gz <= cz + max; gz++) {
				for (int gx = cx + min; gx <= cx + max; gx++) {
					long dx = (long) gx * groupSpan + (groupSpan / 2L) - x;
					long dz = (long) gz * groupSpan + (groupSpan / 2L) - z;
					double centerDist = Math.sqrt((double) dx * dx + (double) dz * dz);
					double edgeDist = Math.max(0.0, centerDist - groupSpan * 0.71);
					if (edgeDist > radius) {
						continue;
					}
					long key = key(lvl, gx, gz);
					if (done.contains(key) || inFlight.contains(key)) {
						continue;
					}
					long priority = computePriority(lvl, dx, dz, centerDist, lookX, lookZ, cosHalfCone, directional);
					jobs.add(new Job(lvl, gx, gz, priority));
				}
			}
		}
		jobs.sort(null);
		return jobs;
	}

	private static long computePriority(
			int lvl,
			long dx,
			long dz,
			double centerDist,
			double lookX,
			double lookZ,
			double cosHalfCone,
			boolean directional
	) {
		double weightedDist = centerDist;
		if (directional) {
			double forward = dx * lookX + dz * lookZ;
			double behind = Math.max(0.0, cosHalfCone * centerDist - forward - NEAR_OMNI_RADIUS * (1.0 + cosHalfCone));
			weightedDist = centerDist + BEHIND_WEIGHT * behind;
		}
		// (never below 0: that is what is zoomed in on)
		long waveDist = Math.round(weightedDist) + LEVEL_LEAD[lvl] - LEVEL_LEAD[LEVEL_LEAD.length - 1];
		int tieBreak = WorldEngine.MAX_LOD_LAYER - lvl;
		return (waveDist << 3) + tieBreak;
	}

	/** Half as fine as the real land, the second level is most of all work: first all of it is drawn quickly, then exactly. */
	private static final long LATE = 1L << 40;
	/** What lies beyond Voxy's render distance is only made for later. */
	private static final long UNSEEN = 1L << 41;
	/** The finest land after all land to the horizon, but for what is right here. */
	private static final long FINE = 1L << 36;
	private volatile int[] shown;

	private double away(Job job) {
		int span = 2 * LodTile.SIZE << job.lvl;
		return Math.hypot((job.groupX + 0.5) * span - this.planX, (job.groupZ + 0.5) * span - this.planZ);
	}

	private boolean unseen(Job job) {
		int[] reach = this.shown;
		if (reach == null) {
			return false;
		}
		int span = 2 * LodTile.SIZE << job.lvl;
		return Math.hypot((job.groupX + 0.5) * span - this.planX, (job.groupZ + 0.5) * span - this.planZ) - span * 0.71 > reach[job.lvl];
	}
	private final it.unimi.dsi.fastutil.longs.LongOpenHashSet rough = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

	private List<Job> later(List<Job> jobs) {
		synchronized (this.done) {
			{
				boolean any = false;
				for (int i = 0; i < jobs.size(); i++) {
					Job job = jobs.get(i);
					if (job.priority >= 0L && job.priority < LATE && this.unseen(job)) {
						jobs.set(i, job = new Job(job.lvl, job.groupX, job.groupZ, job.priority + UNSEEN));
						any = true;
					}
					if (job.lvl == 0 && job.priority >= 0L && job.priority < FINE && this.away(job) > 320.0) {
						jobs.set(i, job = new Job(0, job.groupX, job.groupZ, job.priority + FINE));
						any = true;
					}
					if (job.lvl == 1 && job.priority >= 0L && (job.priority & LATE) == 0L && this.rough.contains(key(1, job.groupX, job.groupZ))) {
						jobs.set(i, new Job(1, job.groupX, job.groupZ, job.priority + LATE));
						any = true;
					}
				}
				if (any) {
					jobs.sort(null);
				}
			}
		}
		return jobs;
	}

	private void work() {
		try (LandTiles gen = new LandTiles(this.view)
				.withBiomeBlend(this.biomeBlend)
				.withTrees(this.trees)) {
			VoxyWriter writer = new VoxyWriter(this.engine);
			while (!this.stopped) {
				Job job = this.queue.poll();
				if (job == null) {
					job = this.queue.poll(2, TimeUnit.SECONDS);
					if (job == null) {
						gen.releaseScratch();
						job = this.queue.take();
					}
				}
				long key = key(job.lvl, job.groupX, job.groupZ);
				boolean quick;
				synchronized (this.done) {
					if (this.done.contains(key) || !this.inFlight.add(key)) {
						continue;
					}
					quick = job.lvl == 1 && !this.rough.contains(key);
				}
				this.busy.incrementAndGet();
				Job again = null;
				try {
					long start = System.nanoTime();
					LodTile[] group = gen.generateGroup(job.lvl, job.groupX, job.groupZ, quick);
					long generated = System.nanoTime();
					while (!this.canWrite.getAsBoolean() && !this.stopped) {
						Thread.sleep(20);
					}
					if (this.stopped || !this.engine.isLive()) {
						break;
					}
					long ready = System.nanoTime();
					writer.writeGroup(group);
					this.writeNanos.addAndGet(System.nanoTime() - ready);
					this.waitingNanos.addAndGet(ready - generated);
					this.generateNanos.addAndGet(generated - start);
					this.tilesDone.addAndGet(4);
					this.chunksDone.addAndGet(16L << (2 * job.lvl));
					if (gen.unfinished()) {
						again = new Job(job.lvl, job.groupX, job.groupZ, Math.max(0L, job.priority) + (1500L << 3));
					} else if (quick) {
						synchronized (this.done) {
							this.rough.add(key);
						}
						again = new Job(job.lvl, job.groupX, job.groupZ, Math.max(0L, job.priority) + LATE);
					} else {
						synchronized (this.done) {
							this.done.add(key);
							this.dirty = true;
						}
					}
				} catch (Throwable t) {
					this.failedGroups.incrementAndGet();
					Farland.LOG.error("[farland] Failed generating LOD {} group ({}, {})", job.lvl, job.groupX, job.groupZ, t);
					if (t instanceof VirtualMachineError err) {
						throw err;
					}
				} finally {
					synchronized (this.done) {
						this.inFlight.remove(key);
					}
					this.busy.decrementAndGet();
					if (again != null) {
						if (!quick && this.queue.isEmpty()) {
							Thread.sleep(250);
						}
						this.queue.add(again);
					}
				}
			}
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
		}
	}

	String status() {
		int[] perLevel = new int[WorldEngine.MAX_LOD_LAYER + 1];
		synchronized (this.done) {
			for (long k : this.done) {
				int lvl = (int) (k >>> 60);
				if (lvl >= 0 && lvl < perLevel.length) {
					perLevel[lvl]++;
				}
			}
		}
		double secs = Math.max(0.001, (System.nanoTime() - this.startedAt) / 1e9);
		long tiles = this.tilesDone.get();
		long chunks = this.chunksDone.get();
		long failed = this.failedGroups.get();
		double divisor = 1e6 * Math.max(1L, tiles);
		String failedPart = failed > 0 ? ", failed " + failed : "";
		return String.format(
				"depth from %.0f, real tiles %d, zoomed in on %d, queued %d, busy %d/%d, done groups l0..l4 %d/%d/%d/%d/%d, quick %d%s, %.1f eff chunks/s, gen %.2f, wait %.2f, write %.2f ms/tile",
				VoxyNear.last,
				VoxyReal.shown(),
				this.zoomed.size(),
				this.queue.size(),
				this.busy.get(),
				this.workers.size(),
				perLevel[0], perLevel[1], perLevel[2], perLevel[3], perLevel[4],
				this.rough.size(),
				failedPart,
				chunks / secs,
				this.generateNanos.get() / divisor,
				this.waitingNanos.get() / divisor,
				this.writeNanos.get() / divisor
		);
	}

	void saveIfDirty() {
		long[] keys;
		long[] realPairs = this.real.takeChangedPairs();
		synchronized (this.done) {
			if (!this.dirty && realPairs == null) {
				return;
			}
			this.dirty = false;
			keys = this.done.toLongArray();
		}
		if (realPairs == null) {
			realPairs = this.real.snapshotPairs();
		}
		Path temp = this.doneFile.resolveSibling(this.doneFile.getFileName() + ".tmp");
		try {
			Files.createDirectories(this.doneFile.getParent());
			try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
				out.writeInt(FILE_VERSION);
				out.writeLong(this.seed);
				out.writeBoolean(this.real.complete);
				out.writeInt(keys.length);
				for (long k : keys) {
					out.writeLong(k);
				}
				out.writeInt(realPairs.length / 2);
				for (long v : realPairs) {
					out.writeLong(v);
				}
			}
			try {
				Files.move(temp, this.doneFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException e) {
				Files.move(temp, this.doneFile, StandardCopyOption.REPLACE_EXISTING);
			}
			if (!this.decorationKey.equals(this.savedDecoration())) {
				Files.writeString(this.decorationFile, this.decorationKey);
			}
		} catch (IOException e) {
			Farland.LOG.warn("[farland] Could not save {}: {}", this.doneFile, e.getMessage());
			this.real.markChanged();
			synchronized (this.done) {
				this.dirty = true;
			}
		}
	}

	private void loadDone() {
		if (!Files.exists(this.doneFile)) {
			return;
		}
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(this.doneFile)))) {
			int version = in.readInt();
			if (version != FILE_VERSION && version != 5 && version != 6 && version != 7 && version != 8 && version != 9 && version != 10 && version != 11 && version != 12 && version != 13 && version != 14 || in.readLong() != this.seed) {
				// v1/v2 stored 2D chunk-column real masks which could leave missing surfaces in partially-ingested
				// chunks. Start fresh in v3; realUnknown remains true so existing non-air voxels in Voxy's storage
				// are preserved while any empty sky holes are immediately filled at full detail.
				return;
			}
			// tiles of an older version are drawn again
			boolean current = version == FILE_VERSION;
			this.realUnknown = !current;
			this.real.complete = in.readBoolean();
			int doneCount = in.readInt();
			for (int i = 0; i < doneCount; i++) {
				long k = in.readLong();
				if (current) {
					this.done.add(k);
				}
				int lvl = (int) (k >>> 60);
				if (lvl >= 1 && lvl <= WorldEngine.MAX_LOD_LAYER) {
					int gx = (int) (((k >>> 30) & 0x3FFFFFFL) << 6) >> 6;
					int gz = (int) ((k & 0x3FFFFFFL) << 6) >> 6;
					this.markDoneGroupCoarseMacros(lvl, gx, gz);
				}
			}
			int pairCount = in.readInt();
			long[] realPairs = new long[pairCount * 2];
			for (int i = 0; i < realPairs.length; i++) {
				realPairs[i] = in.readLong();
			}
			this.real.putAllPairs(realPairs);
		} catch (IOException e) {
			Farland.LOG.warn("[farland] Could not read {}, starting fresh: {}", this.doneFile, e.getMessage());
		}
	}

	private void checkDecoration() {
		if (this.decorationKey.equals(this.savedDecoration())) {
			return;
		}
		synchronized (this.done) {
			this.done.clear();
			this.dirty = true;
		}
		if (!this.realUnknown) {
			this.saveSoon();
		}
	}

	private String savedDecoration() {
		try {
			return Files.exists(this.decorationFile)
					? Files.readString(this.decorationFile).strip()
					: FarConfig.DEFAULT_DECORATION;
		} catch (IOException e) {
			return "";
		}
	}

	void stop() {
		this.stopped = true;
		VoxyReal.stop();
		this.queue.clear();
		for (Thread thread : this.workers) {
			thread.interrupt();
		}
		for (Thread thread : this.workers) {
			try {
				thread.join(10_000L);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
		this.housekeeping.shutdown();
		try {
			this.housekeeping.awaitTermination(10L, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		this.saveIfDirty();
		this.view.close();
		if (this.engine.isLive()) {
			this.engine.releaseRef();
		}
	}

	private void markDoneGroupCoarseMacros(int lvl, int groupX, int groupZ) {
		int shift = WorldEngine.MAX_LOD_LAYER - lvl;
		if (shift == 0) {
			int baseX = groupX * 2;
			int baseZ = groupZ * 2;
			this.real.markCoarseMacro(baseX, baseZ);
			this.real.markCoarseMacro(baseX + 1, baseZ);
			this.real.markCoarseMacro(baseX, baseZ + 1);
			this.real.markCoarseMacro(baseX + 1, baseZ + 1);
		} else {
			this.real.markCoarseMacro((groupX * 2) >> shift, (groupZ * 2) >> shift);
		}
	}

	static long key(int lvl, int groupX, int groupZ) {
		return ((long) lvl << 60) | ((groupX & 0x3FFFFFFL) << 30) | (groupZ & 0x3FFFFFFL);
	}
}
