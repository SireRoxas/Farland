package stilllife.ftfbridge;

import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReferenceArray;
import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Plants of near far-land chunks grow as in real ones: SeedGen Vulkanite's "deterministic feature placement" decorates every
 * real chunk after certain neighbours, whose trees then stand in the way. Its far land grew each chunk alone. Here the same
 * neighbours come first and are there while the chunk grows. Each chunk is grown once, whichever thread asks first.
 */
public final class FarPlants {
   private static final boolean ON = !"false".equals(System.getProperty(StillLifeFtfBridge.MOD_ID + ".far_neighbours"));
   private static final int KEPT = Runtime.getRuntime().maxMemory() > 9_000_000_000L ? 1 << 15 : Runtime.getRuntime().maxMemory() > 5_000_000_000L ? 1 << 13 : 1 << 12;
   private static final ThreadLocal<Around> AROUND = ThreadLocal.withInitial(Around::new);
   private static volatile State state;
   private static volatile boolean broken;

   private FarPlants() {
   }

   private static final class Around {
      Long2ObjectOpenHashMap<BlockState> blocks;
      final Long2IntOpenHashMap[] tops = new Long2IntOpenHashMap[Heightmap.Types.values().length];
      boolean growing;
      int low;
      int high;
   }

   /** A chunk's plants, small: many thousand chunks are kept, so that no tile has to wait for them twice. */
   private record Grown(long key, int[] at, short[] what, BlockState[] kinds) {
      static Grown of(long key, long[] positions, BlockState[] states) {
         int x0 = (ChunkPos.getX(key) << 4) - 512;
         int z0 = (ChunkPos.getZ(key) << 4) - 512;
         int[] at = new int[positions.length];
         short[] what = new short[positions.length];
         java.util.IdentityHashMap<BlockState, Integer> ids = new java.util.IdentityHashMap<>();
         java.util.ArrayList<BlockState> kinds = new java.util.ArrayList<>();
         for (int i = 0; i < positions.length; i++) {
            long p = positions[i];
            // ten bits each across (32 chunks), twelve up, as BlockPos has them
            at[i] = (BlockPos.getX(p) - x0 & 1023) << 22 | (BlockPos.getZ(p) - z0 & 1023) << 12 | BlockPos.getY(p) & 4095;
            Integer id = ids.get(states[i]);
            if (id == null) {
               id = kinds.size();
               ids.put(states[i], id);
               kinds.add(states[i]);
            }

            what[i] = (short)(int)id;
         }

         return new Grown(key, at, what, kinds.toArray(new BlockState[0]));
      }

      long[] positions() {
         int x0 = (ChunkPos.getX(this.key) << 4) - 512;
         int z0 = (ChunkPos.getZ(this.key) << 4) - 512;
         long[] out = new long[this.at.length];
         for (int i = 0; i < out.length; i++) {
            int a = this.at[i];
            out[i] = BlockPos.asLong(x0 + (a >>> 22), a << 20 >> 20, z0 + (a >>> 12 & 1023));
         }

         return out;
      }

      BlockState[] states() {
         BlockState[] out = new BlockState[this.what.length];
         for (int i = 0; i < out.length; i++) {
            out[i] = this.kinds[this.what[i] & 65535];
         }

         return out;
      }
   }

   private static final class State {
      final Object engine;
      final AtomicReferenceArray<Grown> grown = new AtomicReferenceArray<>(KEPT);
      final ConcurrentHashMap<Long, CountDownLatch> busy = new ConcurrentHashMap<>();
      final MethodHandle plants;
      final MethodHandle positions;
      final MethodHandle states;
      final MethodHandle order;
      final MethodHandle make;

      State(Object engine) throws ReflectiveOperationException {
         this.engine = engine;
         MethodHandles.Lookup l = MethodHandles.lookup();
         java.lang.reflect.Method m = engine.getClass().getDeclaredMethod("mJdKKQbuvU", int.class, int.class);
         m.setAccessible(true);
         this.plants = l.unreflect(m).asType(MethodType.methodType(Object.class, Object.class, int.class, int.class));
         this.positions = l.unreflect(m.getReturnType().getMethod("positions")).asType(MethodType.methodType(long[].class, Object.class));
         this.states = l.unreflect(m.getReturnType().getMethod("states")).asType(MethodType.methodType(BlockState[].class, Object.class));
         this.make = l.unreflectConstructor(m.getReturnType().getConstructor(long[].class, BlockState[].class))
            .asType(MethodType.methodType(Object.class, long[].class, BlockState[].class));
         this.order = l.findStatic(Class.forName("mobius.seedgen.p8a6867cc.CvYvraNRdl", true, engine.getClass().getClassLoader()), "mQNPCpyUmL",
            MethodType.methodType(int[][].class, int.class, int.class));
      }

      boolean has(long key) {
         Grown g = this.grown.get((int)HashCommon.mix(key) & KEPT - 1);
         return g != null && g.key == key;
      }

      Object known(long key) throws Throwable {
         Grown g = this.grown.get((int)HashCommon.mix(key) & KEPT - 1);
         return g != null && g.key == key ? (Object)this.make.invokeExact(g.positions(), g.states()) : null;
      }
   }

   // ---------------------------------------------------------------- land first, plants after

   private static final boolean LATER = !"false".equals(System.getProperty(StillLifeFtfBridge.MOD_ID + ".far_plants_later"));
   private static final int THREADS = Integer.getInteger(StillLifeFtfBridge.MOD_ID + ".far_plants_threads",
      Math.max(1, Runtime.getRuntime().availableProcessors() / 2));

   private record Place(int x, int z, int step) {
   }

   /** Tiles drawn with stand-in plants, waiting for their real ones: the nearest to a player first. */
   private static final class Later {
      final Object engine;
      final TerraForgedChunkGenerator generator;
      final ServerLevel level;
      final java.util.function.Consumer<int[]> remake;
      final java.util.LinkedHashSet<Place> waiting = new java.util.LinkedHashSet<>();
      /** Tiles whose real plants were drawn: they never go back to stand-ins, whatever makes them be drawn again. */
      final java.util.Set<Place> done = ConcurrentHashMap.newKeySet();
      int threads;

      Later(Object engine, TerraForgedChunkGenerator generator, ServerLevel level, java.util.function.Consumer<int[]> remake) {
         this.engine = engine;
         this.generator = generator;
         this.level = level;
         this.remake = remake;
      }

      synchronized void add(Place p) {
         this.waiting.add(p);
         if (this.threads < THREADS) {
            this.threads++;
            Thread t = new Thread(this::work, "SGVulkanite worker plants #" + this.threads);
            t.setDaemon(true);
            t.setPriority(Thread.MIN_PRIORITY);
            t.start();
         }
      }

      private boolean over() {
         return later != this || !this.level.getServer().isRunning();
      }

      private synchronized Place next() {
         if (this.waiting.isEmpty() || this.over()) {
            this.threads--;
            return null;
         }

         Place best = null;
         double least = Double.MAX_VALUE;
         for (Place p : this.waiting) {
            double half = 16.0 * p.step;
            double far = Double.MAX_VALUE;
            for (var player : this.level.players()) {
               far = Math.min(far, Math.hypot(player.getX() - p.x - half, player.getZ() - p.z - half));
            }

            if (best == null || far < least) {
               best = p;
               least = far;
            }
         }

         this.waiting.remove(best);
         return best;
      }

      private void work() {
         Place p;
         while ((p = this.next()) != null) {
            try {
               FarGround.exact(this.generator);
               FarGround.whole();
               int w = 32 * p.step;
               State s = state(this.engine);
               for (int cx = (p.x >> 4) - 1; cx <= p.x + w >> 4; cx++) {
                  for (int cz = (p.z >> 4) - 1; cz <= p.z + w >> 4; cz++) {
                     if (this.over()) {
                        break;
                     }

                     Object grown = (Object)s.plants.invokeExact(this.engine, cx, cz);
                  }
               }
            } catch (Throwable t) {
               StillLifeFtfBridge.LOG.debug("[{}] distant ground: plants at {}", StillLifeFtfBridge.MOD_ID, p, t);
            } finally {
               FarGround.end();
            }

            // drawn again, now with them
            this.done.add(p);
            int level = Integer.numberOfTrailingZeros(p.step);
            // one chunk inside the tile: naming all of it would have the tiles around it drawn again too
            int mid = 16 * p.step;
            this.remake.accept(new int[]{p.x + mid, p.z + mid, p.x + mid, p.z + mid, level, level});
         }
      }
   }

   private static volatile Later later;
   private static java.lang.reflect.Field missed;

   /** SeedGen Vulkanite tells where to report land that is to be drawn again. */
   public static void remake(Object engine, java.util.function.Consumer<int[]> remake) {
      try {
         if (ON && LATER && FarGround.ours(engine) && FarGround.generator(engine) instanceof TerraForgedChunkGenerator gen) {
            java.lang.reflect.Field f = Class.forName("mobius.seedgen.p8a6867cc.CSgEFVPfYc$NwFgosCTiE", true, engine.getClass().getClassLoader()).getDeclaredField("fmZNLvbnEA");
            f.setAccessible(true);
            missed = f;
            later = new Later(engine, gen, FarGround.level(engine), remake);
         }
      } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
         StillLifeFtfBridge.LOG.info("[{}] distant ground: plants come with the land ({})", StillLifeFtfBridge.MOD_ID, e.toString());
      }
   }

   /** False: draw this tile without its real plants now, it is drawn again once they have grown. */
   @SuppressWarnings("unchecked")
   public static boolean now(Object engine, int x, int z, int step) {
      Later l = later;
      if (l == null || l.engine != engine || broken) {
         return true;
      }

      Place p = new Place(x, z, step);
      if (l.done.contains(p) || step == 1 && l.done.contains(new Place(x & -64, z & -64, 2))) {
         return true;
      }

      try {
         State s = state(engine);
         boolean all = true;
         for (int cx = (x >> 4) - 1; all && cx <= x + 32 * step >> 4; cx++) {
            for (int cz = (z >> 4) - 1; all && cz <= z + 32 * step >> 4; cz++) {
               all = s.has(ChunkPos.asLong(cx, cz));
            }
         }

         if (all) {
            l.done.add(p);
            return true;
         }

         // not a finished tile: not kept on disk
         ((ThreadLocal<Boolean>)missed.get(null)).set(Boolean.TRUE);
      } catch (ReflectiveOperationException | RuntimeException e) {
         return true;
      }

      l.add(p);
      return false;
   }

   private static State state(Object engine) throws ReflectiveOperationException {
      State s = state;
      if (s == null || s.engine != engine) {
         synchronized (FarPlants.class) {
            s = state;
            if (s == null || s.engine != engine) {
               state = s = new State(engine);
            }
         }
      }

      return s;
   }

   /** The chunk's plants if they are known already, else null: then grow them, and tell end(). */
   public static Object begin(Object engine, int x, int z) {
      if (!ON || broken || !FarGround.ours(engine)) {
         return null;
      }

      Around around = AROUND.get();
      around.blocks = null;
      java.util.Arrays.fill(around.tops, null);
      try {
         State s = state(engine);
         long key = ChunkPos.asLong(x, z);
         while (true) {
            Object known = s.known(key);
            if (known != null) {
               return known;
            }

            CountDownLatch other = s.busy.putIfAbsent(key, new CountDownLatch(1));
            if (other == null) {
               break;
            }

            if (!other.await(20L, TimeUnit.SECONDS)) {
               s.busy.remove(key, other);
            }
         }

         Long2ObjectOpenHashMap<BlockState> blocks = new Long2ObjectOpenHashMap<>();
         for (int[] o : (int[][])s.order.invokeExact(x, z)) {
            Object plants = (Object)s.plants.invokeExact(engine, x + o[0], z + o[1]);
            if (plants != null) {
               long[] at = (long[])s.positions.invokeExact(plants);
               BlockState[] states = (BlockState[])s.states.invokeExact(plants);
               for (int i = 0; i < at.length; i++) {
                  blocks.put(at[i], states[i]);
               }
            }
         }

         around.low = Integer.MAX_VALUE;
         around.high = Integer.MIN_VALUE;
         for (long p : blocks.keySet()) {
            int y = BlockPos.getY(p);
            around.low = Math.min(around.low, y);
            around.high = Math.max(around.high, y);
         }

         // growing the neighbours used this thread's own
         around.blocks = blocks.isEmpty() ? null : blocks;
         java.util.Arrays.fill(around.tops, null);
      } catch (InterruptedException e) {
         Thread.currentThread().interrupt();
      } catch (Throwable t) {
         broken = true;
         StillLifeFtfBridge.LOG.warn("[{}] distant ground: plants grow without their neighbours", StillLifeFtfBridge.MOD_ID, t);
      }

      return null;
   }

   public static void end(Object engine, int x, int z, Object plants) {
      State s = state;
      if (s == null || s.engine != engine) {
         return;
      }

      long key = ChunkPos.asLong(x, z);
      if (plants != null) {
         try {
            s.grown.set((int)HashCommon.mix(key) & KEPT - 1, Grown.of(key, (long[])s.positions.invokeExact(plants), (BlockState[])s.states.invokeExact(plants)));
         } catch (Throwable t) {
            broken = true;
         }
      }

      AROUND.get().blocks = null;
      CountDownLatch mine = s.busy.remove(key);
      if (mine != null) {
         mine.countDown();
      }
   }

   public static void growing(boolean on) {
      AROUND.get().growing = on;
   }

   private static final BlockState AIR = net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
   private static final BlockState WATER = net.minecraft.world.level.block.Blocks.WATER.defaultBlockState();
   private static final BlockState STONE = net.minecraft.world.level.block.Blocks.STONE.defaultBlockState();

   public static BlockState at(int x, int y, int z) {
      Around a = AROUND.get();
      if (!a.growing) {
         return null;
      }

      if (a.blocks != null && y >= a.low && y <= a.high) {
         BlockState s = a.blocks.get(BlockPos.asLong(x, y, z));
         if (s != null) {
            return s;
         }
      }

      FarGround.Ground g = FarGround.groundAt(x, z);
      if (g == null) {
         return null;
      }

      if (y > g.top()) {
         return AIR;
      }

      int d = g.y() - y;
      return d < 0 ? WATER : d < g.under().length ? g.under()[d] : STONE;
   }

   /** The first free block over x/z, or MIN_VALUE: ask the generator. */
   public static int surface(Heightmap.Types type, int x, int z) {
      Around a = AROUND.get();
      if (!a.growing) {
         return Integer.MIN_VALUE;
      }

      FarGround.Ground g = FarGround.groundAt(x, z);
      if (g == null) {
         return Integer.MIN_VALUE;
      }

      int base = (type.isOpaque().test(WATER) ? g.top() : g.y()) + 1;
      if (a.blocks == null || type == Heightmap.Types.WORLD_SURFACE_WG || type == Heightmap.Types.OCEAN_FLOOR_WG) {
         return base;
      }

      Long2IntOpenHashMap tops = a.tops[type.ordinal()];
      if (tops == null) {
         tops = new Long2IntOpenHashMap();
         tops.defaultReturnValue(Integer.MIN_VALUE);
         for (var e : a.blocks.long2ObjectEntrySet()) {
            if (type.isOpaque().test(e.getValue())) {
               long p = e.getLongKey();
               long key = ChunkPos.asLong(BlockPos.getX(p), BlockPos.getZ(p));
               int y = BlockPos.getY(p) + 1;
               if (y > tops.get(key)) {
                  tops.put(key, y);
               }
            }
         }

         a.tops[type.ordinal()] = tops;
      }

      return Math.max(base, tops.get(ChunkPos.asLong(x, z)));
   }
}
