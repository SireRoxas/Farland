package farland.voxy;

import farland.Farland;
import farland.Land;
import farland.LandTiles;
import farland.LodTile;
import it.unimi.dsi.fastutil.longs.LongIterator;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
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
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.other.Mapper;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

public final class VoxySession {
   private static final int FILE_VERSION = 18;
   private static final int REPLAN_DISTANCE = 64;
   private static final int RULE_CHECK_INTERVAL_TICKS = 40;
   private static final double TURN_REPRIORITIZE_DOT = 0.966;
   private static final double NEAR_OMNI_RADIUS = 192.0;
   private static final double BEHIND_WEIGHT = 1.5;
   public static final long[] LEVEL_LEAD = new long[]{2560L, 2380L, 2040L, 1360L, -2500L};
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
   private final PriorityBlockingQueue<VoxySession.Job> queue = new PriorityBlockingQueue<>();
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
   private volatile int[] lastReach;
   private int tickCount;
   private final ExecutorService housekeeping = Executors.newSingleThreadExecutor(task -> {
      Thread t = new Thread(task, "farland-plan");
      t.setDaemon(true);
      return t;
   });
   private final AtomicBoolean planning = new AtomicBoolean();
   private boolean checked;
   private static final int MOST_ZOOMED = 1500;
   private static final long ZOOMED = -4611686018427387904L;
   /** From the middle of the screen to its edge takes as many turns as these; one level finer in the same place takes one. */
   private static final double SPREAD = 8.0;
   /** So many turns later comes what lies behind that which is looked at. */
   private static final double BEHIND = 6.0;
   private final AtomicBoolean looking = new AtomicBoolean();
   private volatile List<VoxySession.Job> zoomed = List.of();
   private Vector3f lookedAt = new Vector3f();
   private double lookedX;
   private double lookedY;
   private double lookedZ;
   private float lookedUp;
   private volatile double radius;
   private volatile double bendFrom;
   private static final int TREES = 5;
   private static final long LAST = 4398046511104L;
   private final AtomicInteger growing = new AtomicInteger();
   private static final long LATE = 1099511627776L;
   private static final long UNSEEN = 2199023255552L;
   private static final long FINE = 68719476736L;
   private volatile int[] shown;
   private volatile Thread checker;
   private final LongOpenHashSet rough = new LongOpenHashSet();
   /** Near land that was made before anything was known of its biomes. It is made again as soon as they are known. */
   private final java.util.concurrent.ConcurrentLinkedQueue<VoxySession.Bare> bare = new java.util.concurrent.ConcurrentLinkedQueue<>();

   private record Bare(VoxySession.Job job, List<net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome>> lacks, long at) {
      /** All its biomes are known, or some of them and the others are long in coming. */
      boolean ready(Land land) {
         int known = 0;

         for (var biome : this.lacks) {
            known += LandTiles.looked(land, biome) > 0 ? 1 : 0;
         }

         return known == this.lacks.size() || known > 0 && System.nanoTime() - this.at > 1500000000L;
      }
   }

   /** Made once, but with biomes in it that were not known well yet. */
   private final LongOpenHashSet tried = new LongOpenHashSet();
   /** The farthest land is sketched first: see Sketch. */
   private static final boolean SKETCH = Integer.getInteger("farland.sketch", 64) > 0;
   private static final long EARLY = 8L;
   /** Sketched land farther than some 8000 blocks away waits until all that is near has its trees and its full detail. */
   private static final long FAR = 64000L;
   /** Jobs from here on make only better what is far away, or are for what is not seen at all. */
   private static final long CALM = 1649267441664L;
   private static final long SOON = 68719476736L;

   VoxySession(Land view, WorldEngine engine, Path doneFile, FarConfig config, BooleanSupplier canWrite) {
      this.view = view;
      this.engine = engine;
      VoxyNear.clear();
      VoxyReal.start(engine, k -> {
         synchronized (this.done) {
            return this.done.contains(key(0, (int)(k >> 32) >> 1, (int)k >> 1));
         }
      });
      this.seed = view.seed;
      this.doneFile = doneFile;
      this.decorationFile = doneFile.resolveSibling("farland-decoration.txt");
      this.decorationKey = config.decorationKey() + ",packs=" + view.packs();
      this.canWrite = canWrite;
      this.biomeBlend = config.biomeBlend;
      this.trees = config.trees;
      this.engine.acquireRef();
      this.real = VoxyLodTree.registerSeedgenEngine(engine);
      this.loadDone();
      this.checkDecoration();
      int threadCount = config.resolvedThreadCount();
      Land.helpers = Math.clamp(threadCount / 2, 1, 4);

      for (int i = 0; i < threadCount; i++) {
         int number = i;
         Thread thread = new Thread(() -> this.work(number), "farland-" + i);
         thread.setDaemon(true);
         thread.setPriority(1);
         this.workers.add(thread);
         thread.start();
      }
   }

   void tick(double x, double z, double lookX, double lookZ, int fovDegrees, Supplier<VoxyDetailRule> ruleSupplier) {
      this.tickCount++;
      boolean moved = Double.isNaN(this.planX) || Math.abs(x - this.planX) > 64.0 || Math.abs(z - this.planZ) > 64.0;
      boolean hasLook = lookX != 0.0 || lookZ != 0.0;
      boolean hasPlanLook = this.planLookX != 0.0 || this.planLookZ != 0.0;
      boolean turned = !moved && hasLook && !this.queue.isEmpty() && (!hasPlanLook || lookX * this.planLookX + lookZ * this.planLookZ < 0.966);
      VoxyDetailRule current = null;
      boolean ruleChanged = false;
      if (moved || this.tickCount % 40 == 0) {
         current = ruleSupplier.get();
         ruleChanged = !Arrays.equals(current.reach(), this.lastReach);
      }

      if ((moved || ruleChanged || turned) && this.planning.compareAndSet(false, true)) {
         double cosHalfCone = cosHalfConeForFov((double)fovDegrees);
         this.planLookX = lookX;
         this.planLookZ = lookZ;
         this.planCosHalfCone = cosHalfCone;
         if (!moved && !ruleChanged) {
            int px = (int)x;
            int pz = (int)z;
            this.view.eyeX = x;
            this.view.eyeZ = z;
            this.housekeep(() -> {
               try {
                  this.reprioritizeQueue(px, pz, lookX, lookZ, cosHalfCone);
               } catch (Throwable var14x) {
                  Farland.LOG.error("[farland] Failed to reprioritize LOD jobs", var14x);
                  if (var14x instanceof VirtualMachineError err) {
                     throw err;
                  }
               } finally {
                  this.planning.set(false);
               }
            });
         } else {
            this.planX = x;
            this.planZ = z;
            this.view.eyeX = x;
            this.view.eyeZ = z;
            this.lastReach = (int[])current.reach().clone();
            this.shown = current.shown();
            VoxyDetailRule plannedRule = current;
            this.housekeep(() -> {
               try {
                  this.plan((int)x, (int)z, lookX, lookZ, cosHalfCone, plannedRule);
               } catch (Throwable var17x) {
                  Farland.LOG.error("[farland] Failed to plan LOD jobs", var17x);
                  if (var17x instanceof VirtualMachineError err) {
                     throw err;
                  }
               } finally {
                  this.planning.set(false);
               }
            });
         }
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
         this.tried.clear();
         this.bare.clear();
         this.dirty = true;
      }

      this.planX = Double.NaN;
   }

   private void housekeep(Runnable task) {
      try {
         this.housekeeping.execute(task);
      } catch (RejectedExecutionException var3) {
      }
   }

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

         int lvl = level((int)(k >>> 60));
         int gx = (int)((k >>> 30 & 67108863L) << 6) >> 6;
         int gz = (int)((k & 67108863L) << 6) >> 6;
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
               WorldSection section = this.engine.acquireIfExists(lvl, gx * 2 + (i & 1), sy, gz * 2 + (i >> 1));
               if (section != null) {
                  any = VoxyLodTree.hasBlocks(Voxys.blocks(section));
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
         this.replan();
      }
   }

   private void tops(int tileX, int tileZ) {
      int low = Math.floorDiv(this.view.minY, 32) >> 4;

      for (int sy = Math.floorDiv(this.view.minY + this.view.height - 1, 32) >> 4; sy >= low; sy--) {
         WorldSection section = this.engine.acquireIfExists(4, tileX, sy, tileZ);
         if (section != null) {
            long[] data = Voxys.blocks(section);
            int at = data.length - 1;

            while (at >= 0 && Mapper.isAir(data[at])) {
               at--;
            }

            section.release();
            for (int cell = 0; at >= 0 && cell < 16; cell++) {
               int top = -1;

               for (int c = 0; c < 64; c++) {
                  int col = ((cell >> 2) * 8 + (c >> 3)) * 32 + (cell & 3) * 8 + (c & 7);
                  int y = 31;

                  while (y > top && Mapper.isAir(data[y << 10 | col])) {
                     y--;
                  }

                  top = Math.max(top, y);
               }

               // (what lies below the uppermost section with anything in it does not matter much: its bottom, then)
               VoxyNear.raiseFine(tileX * 4 + (cell & 3), tileZ * 4 + (cell >> 2), sy * 512 + (top + 1) * 16);
            }

            if (at >= 0) {
               VoxyNear.raise(4, tileX, tileZ, sy * 512 + ((at >> 10) + 1) * 16);
               return;
            }
         }
      }
   }

   private void plan(int x, int z, double lookX, double lookZ, double cosHalfCone, VoxyDetailRule rule) {
      if (!this.checked) {
         this.checked = true;
         // with much explored land it takes a while, and nothing has to wait for it
         this.checker = new Thread(() -> {
            try {
               this.checkDone();
               VoxyNear.ready();
            } catch (RuntimeException e) {
               if (!this.stopped) {
                  Farland.LOG.error("[farland] Failed to look through the saved tiles", e);
               }
            }
         }, "farland-check");
         this.checker.setDaemon(true);
         this.checker.setPriority(1);
         this.checker.start();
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

      this.bare.removeIf(b -> this.away(b.job) > 1500.0);
      List<VoxySession.Job> jobs;
      synchronized (this.done) {
         jobs = planJobs(x, z, lookX, lookZ, cosHalfCone, rule, this.done, this.inFlight);
         this.planTrees(jobs, x, z, lookX, lookZ, cosHalfCone, rule.shown());
         jobs = this.later(jobs);
      }

      this.queue.clear();
      this.queue.addAll(jobs);
      this.queue.addAll(this.zoomed);
   }

   private int adopt() {
      Path region = DimensionType.getStorageFolder(this.view.level.dimension(), this.view.level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
      int found = 0;

      try (DirectoryStream<Path> files = Files.newDirectoryStream(region, "r.*.*.mca")) {
         for (Path file : files) {
            String[] name = file.getFileName().toString().split("\\.");
            int rx = Integer.parseInt(name[1]);
            int rz = Integer.parseInt(name[2]);

            byte[] head;
            try (InputStream in = Files.newInputStream(file)) {
               head = in.readNBytes(4096);
            }

            for (int i = 0; i < head.length / 4 && !this.stopped; i++) {
               if ((head[i * 4] | head[i * 4 + 1] | head[i * 4 + 2] | head[i * 4 + 3]) != 0 && this.adopt((rx << 5) + (i & 31), (rz << 5) + (i >> 5))) {
                  found++;
               }
            }
         }
      } catch (RuntimeException | IOException var17) {
         Farland.LOG.debug("[farland] no explored chunks read", var17);
      }

      return found;
   }

   private boolean adopt(int cx, int cz) {
      boolean any = false;
      int low = this.view.minY >> 4;
      int high = low + (this.view.height >> 4);

      for (int sy = low >> 1; sy <= high >> 1; sy++) {
         WorldSection section = this.engine.acquireIfExists(0, cx >> 1, sy, cz >> 1);
         if (section != null) {
            try {
               long[] raw = Voxys.blocks(section);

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
      }

      return any;
   }

   private static boolean hasBlocks(long[] raw, int x0, int y0, int z0) {
      for (int y = y0; y < y0 + 16; y++) {
         for (int z = z0; z < z0 + 16; z++) {
            for (int x = x0; x < x0 + 16; x++) {
               if (!Mapper.isAir(raw[y << 10 | z << 5 | x])) {
                  return true;
               }
            }
         }
      }

      return false;
   }

   void look(float zoom, float up, float across, Vec3 eye, Vector3f look, Vector3f top, Vector3f left, Supplier<double[]> rule) {
      if (!(zoom < 1.4F) && !(up <= 0.0F) && !(across <= 0.0F)) {
         boolean same = Math.abs(up / Math.max(0.001F, this.lookedUp) - 1.0F) < 0.1F
            && look.angle(this.lookedAt) < 0.15F / up
            && eye.distanceToSqr(this.lookedX, this.lookedY, this.lookedZ) < 1024.0;
         if (!same && this.looking.compareAndSet(false, true)) {
            this.lookedUp = up;
            this.lookedAt = look;
            this.lookedX = eye.x;
            this.lookedY = eye.y;
            this.lookedZ = eye.z;
            double[] splits = rule.get();
            this.radius = (double)VoxyCurve.radius();
            this.bendFrom = (double)VoxyCurve.start();
            this.housekeep(() -> {
               try {
                  this.zoomIn(up, across, eye, look, top, left, splits);
               } catch (LinkageError | RuntimeException var12) {
                  Farland.LOG.error("[farland] Zooming in failed", var12);
               } finally {
                  this.looking.set(false);
               }
            });
         }
      } else {
         VoxyReal.want(new long[0]);
         if (!this.zoomed.isEmpty()) {
            this.zoomed = List.of();
            this.lookedUp = 0.0F;
            this.replan();
         }
      }
   }

   private double[] flat(Vec3 eye, double away, double y) {
      double r = this.radius;
      if (!(r <= 0.0) && !(away <= this.bendFrom)) {
         double base = Math.floor(eye.y / 32.0) * 32.0;
         double up = r + y - base;
         double local = Math.hypot(away - this.bendFrom, up);
         return new double[]{this.bendFrom + Math.atan2(away - this.bendFrom, up) * local, local - r + base};
      } else {
         return new double[]{away, y};
      }
   }

   private double[] bent(Vec3 eye, double away, double y) {
      double r = this.radius;
      if (!(r <= 0.0) && !(away <= this.bendFrom)) {
         double base = Math.floor(eye.y / 32.0) * 32.0;
         double local = Math.max(1.0, r + y - base);
         double turn = (away - this.bendFrom) / local;
         return new double[]{this.bendFrom + Math.sin(turn) * local, y + (Math.cos(turn) - 1.0) * local};
      } else {
         return new double[]{away, y};
      }
   }

   private double ground(Vec3 eye, Vector3f look, double far) {
      double d = 16.0;
      double before = Double.MAX_VALUE;

      while (d < far) {
         double h = Math.hypot((double)look.x(), (double)look.z()) * d;
         double[] flat = this.flat(eye, h, eye.y + (double)look.y() * d);
         double y = flat[1];
         double wide = h < 0.001 ? 0.0 : flat[0] / h;
         if (y > (double)(this.view.minY + this.view.height) && y > before) {
            return -1.0;
         }

         before = y;
         double over = y - (double)this.view.ground((int)(eye.x + (double)look.x() * d * wide), (int)(eye.z + (double)look.z() * d * wide));
         if (over <= 0.0) {
            return d;
         }

         d += Math.max(d * 0.004 + 4.0, over * 0.4);
      }

      return -1.0;
   }

   private void zoomIn(float up, float across, Vec3 eye, Vector3f look, Vector3f top, Vector3f left, double[] splits) {
      double far = splits[3];
      double hit = this.ground(eye, look, far);
      Vector3f aim = look;

      for (int i = 1; hit < 0.0 && i <= 4; i++) {
         aim = new Vector3f(top).mul(-0.24F * (float)i / up).add(look).normalize();
         hit = this.ground(eye, aim, far);
      }

      List<VoxySession.Job> base = this.base(up, across, eye, look, top, left);
      if (hit < 0.0) {
         List<VoxySession.Job> before = this.zoomed;
         this.zoomed = base;
         this.queue.removeAll(new HashSet<>(before));
         this.queue.addAll(base);
         VoxyReal.want(new long[0]);
      } else {
         double level = Math.hypot((double)aim.x(), (double)aim.z()) * hit;
         double[] flat = this.flat(eye, level, eye.y + (double)aim.y() * hit);
         double wide = level < 0.001 ? hit : hit * flat[0] / level;
         double hx = eye.x + (double)aim.x() * wide;
         double hy = Math.min(flat[1], (double)(this.view.minY + this.view.height));
         double hz = eye.z + (double)aim.z() * wide;
         double target = Math.hypot(hx - eye.x, hz - eye.z);
         List<VoxySession.Job> jobs = new ArrayList<>(base);
         List<VoxySession.Job> real = new ArrayList<>();
         double clear = splits[5];
         synchronized (this.done) {
            for (int lvl = 3; lvl >= 0; lvl--) {
               if (!(splits[lvl] <= 0.0)) {
                  int span = 64 << lvl;
                  int cx = Math.floorDiv((int)hx, span);
                  int cz = Math.floorDiv((int)hz, span);
                  int r = (int)Math.min(48.0, hit * 1.5 / (double)Math.min(up, across) / (double)span + 2.0);
                  List<VoxySession.Job> here = new ArrayList<>();

                  for (int gz = cz - r; gz <= cz + r; gz++) {
                     for (int gx = cx - r; gx <= cx + r; gx++) {
                        double dx = ((double)gx + 0.5) * (double)span - eye.x;
                        double dz = ((double)gz + 0.5) * (double)span - eye.z;
                        double off = Math.hypot(dx - (hx - eye.x), dz - (hz - eye.z)) / (double)span;
                        double away = Math.hypot(dx, dz);
                        double[] drawn = this.bent(eye, away, hy);
                        double dy = drawn[1] - eye.y;
                        if (away > 0.001) {
                           dx *= drawn[0] / away;
                           dz *= drawn[0] / away;
                        }

                        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        double ahead = dx * (double)look.x() + dy * (double)look.y() + dz * (double)look.z();
                        double round = (double)span * 0.75;
                        if (!(dist - round > splits[lvl]) && !(ahead + round <= 0.0)) {
                           double side = Math.abs(dx * (double)left.x() + dy * (double)left.y() + dz * (double)left.z());
                           double above = Math.abs(dx * (double)top.x() + dy * (double)top.y() + dz * (double)top.z());
                           double depth = Math.max(ahead, 1.0);
                           if (!(side > depth / (double)across + round) && !(above > depth / (double)up + round + 160.0)) {
                              if (lvl == 0 && dist - round < clear) {
                                 real.add(new VoxySession.Job(0, gx, gz, (long)(off * 64.0)));
                              }

                              long key = key(lvl, gx, gz);
                              if (!this.done.contains(key) && !this.inFlight.contains(key)) {
                                 // how far from the middle of the screen, where its edge is 1. The middle gets all its detail
                                 // first, and from there it spreads
                                 double aside = Math.hypot(side * (double)across, above * (double)up) / depth;
                                 double rim = Math.max(0.0, aside - round * (double)up / depth);
                                 double turn = rim * SPREAD + (double)(3 - lvl) + (away - round > target + (double)span ? BEHIND : 0.0);
                                 here.add(new VoxySession.Job(lvl, gx, gz, ZOOMED + (1L << 24) + ((long)(Math.min(turn, 4096.0) * 1024.0) << 12) + Math.min(4095L, (long)(off * 16.0))));
                              }
                           }
                        }
                     }
                  }

                  here.sort(null);
                  jobs.addAll(here.subList(0, Math.min(here.size(), 1500)));
               }
            }
         }

         real.sort(null);
         long[] tiles = new long[Math.min(real.size() * 4, 320)];

         for (int i = 0; i < tiles.length; i++) {
            VoxySession.Job job = real.get(i >> 2);
            tiles[i] = VoxyReal.key(job.groupX() * 2 + (i & 1), job.groupZ() * 2 + (i >> 1 & 1));
         }

         VoxyReal.want(tiles);
         List<VoxySession.Job> before = this.zoomed;
         this.zoomed = jobs;
         this.queue.removeAll(new HashSet<>(before));
         this.queue.addAll(jobs);
      }
   }

   /**
    * The coarsest land of all that is in sight, the nearest first. Without it, what is looked at from afar would stand in a hole, for what
    * lies between may not have had its turn yet.
    */
   private List<VoxySession.Job> base(float up, float across, Vec3 eye, Vector3f look, Vector3f top, Vector3f left) {
      List<VoxySession.Job> jobs = new ArrayList<>();
      int[] reach = this.lastReach;
      if (reach == null) {
         return jobs;
      }

      int span = 64 << 4;
      int r = reach[4] / span + 1;
      int cx = Math.floorDiv((int)eye.x, span);
      int cz = Math.floorDiv((int)eye.z, span);
      double round = (double)span * 0.75;
      double sea = (double)this.view.level.getSeaLevel();
      synchronized (this.done) {
         for (int gz = cz - r; gz <= cz + r; gz++) {
            for (int gx = cx - r; gx <= cx + r; gx++) {
               double dx = ((double)gx + 0.5) * (double)span - eye.x;
               double dz = ((double)gz + 0.5) * (double)span - eye.z;
               double away = Math.hypot(dx, dz);
               if (!(away - round > (double)reach[4])) {
                  double[] drawn = this.bent(eye, away, sea);
                  double dy = drawn[1] - eye.y;
                  if (away > 0.001) {
                     dx *= drawn[0] / away;
                     dz *= drawn[0] / away;
                  }

                  double ahead = dx * (double)look.x() + dy * (double)look.y() + dz * (double)look.z();
                  double side = Math.abs(dx * (double)left.x() + dy * (double)left.y() + dz * (double)left.z());
                  double above = Math.abs(dx * (double)top.x() + dy * (double)top.y() + dz * (double)top.z());
                  double depth = Math.max(ahead, 1.0);
                  long key = key(4, gx, gz);
                  if (ahead + round > 0.0
                     && side <= depth / (double)across + round
                     && above <= depth / (double)up + round + (double)(this.view.height / 2)
                     && !this.done.contains(key)
                     && !this.inFlight.contains(key)) {
                     jobs.add(new VoxySession.Job(4, gx, gz, ZOOMED + (long)away));
                  }
               }
            }
         }
      }

      jobs.sort(null);
      return jobs;
   }

   private void reprioritizeQueue(int x, int z, double lookX, double lookZ, double cosHalfCone) {
      List<VoxySession.Job> drained = new ArrayList<>(this.queue.size());
      this.queue.drainTo(drained);
      if (!drained.isEmpty()) {
         boolean directional = lookX != 0.0 || lookZ != 0.0;
         List<VoxySession.Job> rescored = new ArrayList<>(drained.size());

         for (VoxySession.Job job : drained) {
            if (job.priority < 0L) {
               rescored.add(job);
            } else {
               int groupSpan = 64 << level(job.lvl);
               long dx = (long)job.groupX * (long)groupSpan + (long)groupSpan / 2L - (long)x;
               long dz = (long)job.groupZ * (long)groupSpan + (long)groupSpan / 2L - (long)z;
               double centerDist = Math.hypot((double)dx, (double)dz);
               long priority = computePriority(level(job.lvl), dx, dz, centerDist, lookX, lookZ, cosHalfCone, directional)
                  + (job.lvl == 5 ? 4398046511104L : 0L);
               rescored.add(new VoxySession.Job(job.lvl, job.groupX, job.groupZ, priority));
            }
         }

         rescored.sort(null);
         this.queue.addAll(this.later(rescored));
      }
   }

   public static List<VoxySession.Job> planJobs(int x, int z, VoxyDetailRule rule, LongSet done, LongSet inFlight) {
      return planJobs(x, z, 0.0, 0.0, 0.5, rule, done, inFlight);
   }

   public static List<VoxySession.Job> planJobs(
      int x, int z, double lookX, double lookZ, double cosHalfCone, VoxyDetailRule rule, LongSet done, LongSet inFlight
   ) {
      List<VoxySession.Job> jobs = new ArrayList<>();
      int[] reach = rule.reach();
      boolean directional = lookX != 0.0 || lookZ != 0.0;

      for (int lvl = 4; lvl >= 0; lvl--) {
         int radius = reach[lvl];
         if (radius > 0) {
            int groupSpan = 64 << lvl;
            int min = Math.floorDiv(-radius, groupSpan) - 1;
            int max = Math.floorDiv(radius, groupSpan) + 1;
            int cx = Math.floorDiv(x, groupSpan);
            int cz = Math.floorDiv(z, groupSpan);

            for (int gz = cz + min; gz <= cz + max; gz++) {
               for (int gx = cx + min; gx <= cx + max; gx++) {
                  long dx = (long)gx * (long)groupSpan + (long)groupSpan / 2L - (long)x;
                  long dz = (long)gz * (long)groupSpan + (long)groupSpan / 2L - (long)z;
                  double centerDist = Math.sqrt((double)dx * (double)dx + (double)dz * (double)dz);
                  double edgeDist = Math.max(0.0, centerDist - (double)groupSpan * 0.71);
                  if (!(edgeDist > (double)radius)) {
                     long key = key(lvl, gx, gz);
                     if (!done.contains(key) && !inFlight.contains(key)) {
                        long priority = computePriority(lvl, dx, dz, centerDist, lookX, lookZ, cosHalfCone, directional);
                        jobs.add(new VoxySession.Job(lvl, gx, gz, priority));
                     }
                  }
               }
            }
         }
      }

      jobs.sort(null);
      return jobs;
   }

   private static long computePriority(int lvl, long dx, long dz, double centerDist, double lookX, double lookZ, double cosHalfCone, boolean directional) {
      double weightedDist = centerDist;
      if (directional) {
         double forward = (double)dx * lookX + (double)dz * lookZ;
         double behind = Math.max(0.0, cosHalfCone * centerDist - forward - 192.0 * (1.0 + cosHalfCone));
         weightedDist = centerDist + 1.5 * behind;
      }

      long waveDist = Math.round(weightedDist) + LEVEL_LEAD[lvl] - LEVEL_LEAD[LEVEL_LEAD.length - 1];
      int tieBreak = 4 - lvl;
      return (waveDist << 3) + (long)tieBreak;
   }

   private static int level(int kind) {
      return kind == 5 ? 2 : kind;
   }

   private void planTrees(List<VoxySession.Job> jobs, int x, int z, double lookX, double lookZ, double cosHalfCone, int[] shown) {
      if (this.trees && shown != null && shown[2] > 0) {
         int span = 256;
         int r = shown[2] / span + 1;
         int cx = Math.floorDiv(x, span);
         int cz = Math.floorDiv(z, span);
         boolean directional = lookX != 0.0 || lookZ != 0.0;

         for (int gz = cz - r; gz <= cz + r; gz++) {
            for (int gx = cx - r; gx <= cx + r; gx++) {
               long dx = (long)gx * (long)span + (long)span / 2L - (long)x;
               long dz = (long)gz * (long)span + (long)span / 2L - (long)z;
               double dist = Math.sqrt((double)dx * (double)dx + (double)dz * (double)dz);
               if (!(dist - (double)span * 0.71 > (double)shown[2]) && !(dist + (double)span * 0.71 < (double)shown[1]) && this.done.contains(key(2, gx, gz))) {
                  long key = key(5, gx, gz);
                  if (!this.done.contains(key) && !this.inFlight.contains(key)) {
                     jobs.add(new VoxySession.Job(5, gx, gz, 4398046511104L + computePriority(2, dx, dz, dist, lookX, lookZ, cosHalfCone, directional)));
                  }
               }
            }
         }
      }
   }

   private boolean treesSeen(VoxySession.Job job) {
      int[] reach = this.shown;
      if (this.trees && reach != null && job.lvl == 2) {
         double dist = this.away(job);
         return dist - 182.0 <= (double)reach[2] && dist + 182.0 >= (double)reach[1];
      } else {
         return false;
      }
   }

   private boolean covered(VoxySession.Job job) {
      int[] reach = this.shown;
      return reach != null && job.lvl == 1 && this.away(job) + 182.0 < (double)reach[0] * 0.9;
   }

   /**
    * How much later land with guessed trees gets its real ones. Close by they are seen best: there it is the turn of the land itself, by its
    * distance. Farther out all that is in sight is first there at all.
    */
   private long wait(VoxySession.Job job) {
      if (this.covered(job)) {
         return 5497558138880L;
      }
      return this.away(job) < 700.0 && !this.unseen(job) ? 0L : 1099511627776L;
   }

   private double away(VoxySession.Job job) {
      int span = 64 << level(job.lvl);
      return Math.hypot(((double)job.groupX + 0.5) * (double)span - this.planX, ((double)job.groupZ + 0.5) * (double)span - this.planZ);
   }

   private boolean unseen(VoxySession.Job job) {
      int[] reach = this.shown;
      if (reach == null) {
         return false;
      } else {
         int span = 64 << job.lvl;
         return Math.hypot(((double)job.groupX + 0.5) * (double)span - this.planX, ((double)job.groupZ + 0.5) * (double)span - this.planZ)
               - (double)span * 0.71
            > (double)reach[job.lvl];
      }
   }

   private List<VoxySession.Job> later(List<VoxySession.Job> jobs) {
      synchronized (this.done) {
         boolean any = false;

         for (int i = 0; i < jobs.size(); i++) {
            VoxySession.Job job = jobs.get(i);
            long first = this.first(job);
            if (first < job.priority) {
               jobs.set(i, new VoxySession.Job(job.lvl, job.groupX, job.groupZ, first));
               any = true;
               continue;
            }

            if (SKETCH && job.lvl == 4 && job.priority >= 0L && !this.rough.contains(key(4, job.groupX, job.groupZ))) {
               // a sketch of the horizon takes next to nothing: it is there before all but what is right here
               jobs.set(i, new VoxySession.Job(4, job.groupX, job.groupZ, Math.min(job.priority, SOON - 1L) / EARLY));
               any = true;
               continue;
            }

            if (SKETCH && job.lvl == 4 && job.priority >= FAR && job.priority < SOON) {
               jobs.set(i, new VoxySession.Job(4, job.groupX, job.groupZ, whole(job.priority)));
               any = true;
               continue;
            }

            if (job.priority >= 0L && job.priority < 1099511627776L && this.unseen(job)) {
               jobs.set(i, job = new VoxySession.Job(job.lvl, job.groupX, job.groupZ, job.priority + 2199023255552L));
               any = true;
            }

            if (job.lvl == 0 && job.priority >= 0L && job.priority < 68719476736L && this.away(job) > 320.0) {
               jobs.set(i, job = new VoxySession.Job(0, job.groupX, job.groupZ, job.priority + 68719476736L));
               any = true;
            }

            if (job.lvl == 1 && job.priority >= 0L && (job.priority & 1099511627776L) == 0L && this.rough.contains(key(1, job.groupX, job.groupZ))) {
               jobs.set(i, new VoxySession.Job(1, job.groupX, job.groupZ, job.priority + this.wait(job)));
               any = true;
            }
         }

         if (any) {
            jobs.sort(null);
         }

         return jobs;
      }
   }

   /**
    * What is seen from right here comes before most of the horizon, from coarse to fine. (A sketch has its distance in blocks for a priority: this
    * land has its turn when the sketches have got that far.)
    */
   private long first(VoxySession.Job job) {
      if (!SKETCH || job.priority < 0L || job.lvl > 2 || this.rough.contains(key(job.lvl, job.groupX, job.groupZ)) || this.tried.contains(key(job.lvl, job.groupX, job.groupZ)) || this.unseen(job)) {
         return job.priority;
      }

      // (as far as it counts for: land behind counts as farther away)
      long far = (job.priority >> 3) - LEVEL_LEAD[job.lvl] + LEVEL_LEAD[4];
      return far < NEAR[job.lvl] ? Math.min(job.priority, TURN[job.lvl] + Math.max(0L, far)) : job.priority;
   }

   private static final long[] NEAR = new long[]{130L, 400L, 700L};
   private static final long[] TURN = new long[]{3500L, 2000L, 1200L};

   private static long whole(long priority) {
      return priority < FAR ? priority : CALM + priority;
   }

   /**
    * Whether this thread is to rest: what is near is there in full detail and the horizon is sketched, so that what is left only makes better what
    * is far away. A third of the threads does that, and leaves the processor to the game. (Suggested by Arona74.)
    */
   private boolean rests(int number) {
      if (number < Math.max(1, (this.workers.size() + 1) / 3)) {
         return false;
      }

      VoxySession.Job next = this.queue.peek();
      return next != null && next.priority >= CALM;
   }

   private void work(int number) {
      try (LandTiles gen = new LandTiles(this.view).withBiomeBlend(this.biomeBlend).withTrees(this.trees)) {
         VoxyWriter writer = new VoxyWriter(this.engine);

         while (!this.stopped) {
            if (this.rests(number)) {
               Thread.sleep(200L);
               continue;
            }

            for (VoxySession.Bare b : this.bare) {
               if (b.ready(this.view) && this.bare.remove(b)) {
                  this.queue.add(b.job);
               }
            }

            VoxySession.Job job = this.queue.poll();
            if (job == null) {
               job = this.queue.poll(2L, TimeUnit.SECONDS);
               if (job == null) {
                  gen.releaseScratch();
                  job = this.queue.take();
               }
            }

            boolean exact = job.lvl == 5;
            if (exact && this.growing.get() >= Math.max(1, this.workers.size() * 3 / 4)) {
               this.queue.add(job);
               Thread.sleep(400L);
            } else {
               long key = key(job.lvl, job.groupX, job.groupZ);
               boolean quick;
               synchronized (this.done) {
                  if (this.done.contains(key) || !this.inFlight.add(key)) {
                     continue;
                  }

                  // (zoomed in there is something to be seen already, and it is not to lose its trees for a while)
                  // Nor where the land is there with its own trees, if in bigger blocks: a guess at them must not take their place.
                  quick = (job.lvl == 1 && job.priority >= 0L && !this.done.contains(key(5, job.groupX >> 1, job.groupZ >> 1)) || job.lvl == 4 && SKETCH)
                     && !this.rough.contains(key);
               }

               this.busy.incrementAndGet();
               if (exact) {
                  this.growing.incrementAndGet();
               }

               VoxySession.Job again = null;

               try {
                  long start = System.nanoTime();
                  LodTile[] group = exact ? gen.generateTrees(2, job.groupX, job.groupZ)
                     : (quick && job.lvl == 4 ? gen.sketch(job.groupX, job.groupZ) : gen.generateGroup(job.lvl, job.groupX, job.groupZ, quick));
                  long generated = System.nanoTime();

                  while (!this.canWrite.getAsBoolean() && !this.stopped) {
                     Thread.sleep(20L);
                  }

                  // what was made while the world closed may lack its buildings
                  if (this.stopped || this.view.over() || !this.engine.isLive()) {
                     break;
                  }

                  long ready = System.nanoTime();
                  // its trees are not known yet: the coarser land that is there may have some, and a bare patch must not take its place
                  if (!quick || job.lvl != 1 || !gen.blank() || !writer.hold(group)) {
                     writer.writeGroup(group);
                  }

                  this.writeNanos.addAndGet(System.nanoTime() - ready);
                  this.waitingNanos.addAndGet(ready - generated);
                  this.generateNanos.addAndGet(generated - start);
                  this.tilesDone.addAndGet(4L);
                  this.chunksDone.addAndGet(16L << 2 * level(job.lvl));
                  if (gen.unfinished()) {
                     synchronized (this.done) {
                        this.tried.add(key);
                     }

                     if (gen.blank() && (job.lvl == 1 || job.lvl == 2) && job.priority >= 0L && job.priority < 4000L) {
                        this.bare.add(new VoxySession.Bare(job, gen.lacking(), System.nanoTime()));
                     } else {
                        again = new VoxySession.Job(job.lvl, job.groupX, job.groupZ, Math.max(0L, job.priority) + 12000L);
                     }
                  } else if (quick && job.lvl == 4) {
                     synchronized (this.done) {
                        this.rough.add(key);
                     }

                     // the land itself comes when it would have come without a sketch
                     again = new VoxySession.Job(4, job.groupX, job.groupZ, job.priority >= 0L && job.priority < SOON ? whole(job.priority * EARLY) : job.priority);
                  } else if (quick) {
                     synchronized (this.done) {
                        this.rough.add(key);
                     }

                     again = new VoxySession.Job(
                        job.lvl,
                        job.groupX,
                        job.groupZ,
                        Math.max(0L, job.priority) % 1099511627776L + this.wait(job)
                     );
                  } else {
                     synchronized (this.done) {
                        this.done.add(key);
                        this.dirty = true;
                     }

                     if (this.treesSeen(job)) {
                        again = new VoxySession.Job(5, job.groupX, job.groupZ, 4398046511104L + Math.max(0L, job.priority) % 1099511627776L);
                     }
                  }
               } catch (Throwable var40) {
                  if (this.view.over() && (!(var40 instanceof VirtualMachineError) || var40 instanceof StackOverflowError)) {
                     break;
                  }

                  this.failedGroups.incrementAndGet();
                  Farland.LOG.error("[farland] Failed generating LOD {} group ({}, {})", new Object[]{job.lvl, job.groupX, job.groupZ, var40});
                  // (a method that calls itself without end is a mistake in one place: the thread can go on)
                  if (var40 instanceof VirtualMachineError err && !(var40 instanceof StackOverflowError)) {
                     throw err;
                  }
               } finally {
                  synchronized (this.done) {
                     this.inFlight.remove(key);
                  }

                  this.busy.decrementAndGet();
                  if (exact) {
                     this.growing.decrementAndGet();
                  }

                  if (again != null) {
                     if (!quick && again.lvl != 5 && this.queue.isEmpty()) {
                        Thread.sleep(250L);
                     }

                     this.queue.add(again);
                  }
               }
            }
         }
      } catch (InterruptedException var44) {
         Thread.currentThread().interrupt();
      }
   }

   private int sketched(int lvl) {
      synchronized (this.done) {
         return (int)this.rough.longStream().filter(k -> k >>> 60 == (long)lvl).count();
      }
   }

   String status() {
      int[] perLevel = new int[6];
      synchronized (this.done) {
         LongIterator var3 = this.done.iterator();

         while (var3.hasNext()) {
            long k = (Long)var3.next();
            int lvl = (int)(k >>> 60);
            if (lvl >= 0 && lvl < perLevel.length) {
               perLevel[lvl]++;
            }
         }
      }

      double secs = Math.max(0.001, (double)(System.nanoTime() - this.startedAt) / 1.0E9);
      long tiles = this.tilesDone.get();
      long chunks = this.chunksDone.get();
      long failed = this.failedGroups.get();
      double divisor = 1000000.0 * (double)Math.max(1L, tiles);
      String failedPart = failed > 0L ? ", failed " + failed : "";
      return String.format(
         "depth from %.0f, real tiles %d, zoomed in on %d, queued %d, busy %d/%d, done groups l0..l4 %d/%d/%d/%d/%d, quick %d, sketched %d%s, trees %d, %.1f eff chunks/s, gen %.2f, wait %.2f, write %.2f ms/tile",
         VoxyNear.last,
         VoxyReal.shown(),
         this.zoomed.size(),
         this.queue.size(),
         this.busy.get(),
         this.workers.size(),
         perLevel[0],
         perLevel[1],
         perLevel[2],
         perLevel[3],
         perLevel[4],
         this.sketched(1),
         this.sketched(4),
         failedPart,
         perLevel[5],
         (double)chunks / secs,
         (double)this.generateNanos.get() / divisor,
         (double)this.waitingNanos.get() / divisor,
         (double)this.writeNanos.get() / divisor
      );
   }

   void saveIfDirty() {
      long[] realPairs = this.real.takeChangedPairs();
      long[] keys;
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
         } catch (AtomicMoveNotSupportedException var13) {
            Files.move(temp, this.doneFile, StandardCopyOption.REPLACE_EXISTING);
         }

         if (!this.decorationKey.equals(this.savedDecoration())) {
            Files.writeString(this.decorationFile, this.decorationKey);
         }
      } catch (IOException var15) {
         Farland.LOG.warn("[farland] Could not save {}: {}", this.doneFile, var15.getMessage());
         this.real.markChanged();
         synchronized (this.done) {
            this.dirty = true;
         }
      }
   }

   private void loadDone() {
      if (Files.exists(this.doneFile)) {
         try {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(this.doneFile)))) {
               int version = in.readInt();
               if ((
                     version == FILE_VERSION
                        || version == 17
                        || version == 16
                        || version == 5
                        || version == 6
                        || version == 7
                        || version == 8
                        || version == 9
                        || version == 10
                        || version == 11
                        || version == 12
                        || version == 13
                        || version == 14
                        || version == 15
                  )
                  && in.readLong() == this.seed) {
                  boolean current = version == FILE_VERSION;
                  this.realUnknown = !current;
                  this.real.complete = in.readBoolean();
                  int doneCount = in.readInt();

                  for (int i = 0; i < doneCount; i++) {
                     long k = in.readLong();
                     if (current) {
                        this.done.add(k);
                     }

                     int lvl = (int)(k >>> 60);
                     if (lvl >= 1 && lvl <= 4) {
                        int gx = (int)((k >>> 30 & 67108863L) << 6) >> 6;
                        int gz = (int)((k & 67108863L) << 6) >> 6;
                        this.markDoneGroupCoarseMacros(lvl, gx, gz);
                     }
                  }

                  int pairCount = in.readInt();
                  long[] realPairs = new long[pairCount * 2];

                  for (int i = 0; i < realPairs.length; i++) {
                     realPairs[i] = in.readLong();
                  }

                  this.real.putAllPairs(realPairs);
                  return;
               }
            }
         } catch (IOException var13) {
            Farland.LOG.warn("[farland] Could not read {}, starting fresh: {}", this.doneFile, var13.getMessage());
         }
      }
   }

   private void checkDecoration() {
      if (!this.decorationKey.equals(this.savedDecoration())) {
         synchronized (this.done) {
            this.done.clear();
            this.dirty = true;
         }

         if (!this.realUnknown) {
            this.saveSoon();
         }
      }
   }

   private String savedDecoration() {
      try {
         return Files.exists(this.decorationFile) ? Files.readString(this.decorationFile).strip() : "trees=true";
      } catch (IOException var2) {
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

      long until = System.nanoTime() + 10000000000L;

      for (Thread thread : this.workers) {
         try {
            thread.join(Math.max(1L, (until - System.nanoTime()) / 1000000L));
         } catch (InterruptedException var5) {
            Thread.currentThread().interrupt();
         }
      }

      this.housekeeping.shutdown();

      try {
         Thread check = this.checker;
         if (check != null) {
            check.join(10000L);
         }

         this.housekeeping.awaitTermination(10L, TimeUnit.SECONDS);
      } catch (InterruptedException var4) {
         Thread.currentThread().interrupt();
      }

      this.saveIfDirty();
      this.view.close();
      if (this.engine.isLive()) {
         this.engine.releaseRef();
      }
   }

   private void markDoneGroupCoarseMacros(int lvl, int groupX, int groupZ) {
      int shift = 4 - lvl;
      if (shift == 0) {
         int baseX = groupX * 2;
         int baseZ = groupZ * 2;
         this.real.markCoarseMacro(baseX, baseZ);
         this.real.markCoarseMacro(baseX + 1, baseZ);
         this.real.markCoarseMacro(baseX, baseZ + 1);
         this.real.markCoarseMacro(baseX + 1, baseZ + 1);
      } else {
         this.real.markCoarseMacro(groupX * 2 >> shift, groupZ * 2 >> shift);
      }
   }

   static long key(int lvl, int groupX, int groupZ) {
      return (long)lvl << 60 | ((long)groupX & 67108863L) << 30 | (long)groupZ & 67108863L;
   }

   public static record Job(int lvl, int groupX, int groupZ, long priority) implements Comparable<VoxySession.Job> {
      public int compareTo(VoxySession.Job other) {
         return Long.compare(this.priority, other.priority);
      }
   }
}
