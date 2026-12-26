package farland;

import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

/**
 * Real chunks grow their things as far ones do: without seeing what the chunks around them grew. In the game whichever chunk
 * is made first gets in the others' way, so the same forest comes out different on every visit and no far land could match it.
 * What a chunk grows is held back until all of it is there; where it meets a neighbour's, {@link Woods#rank} decides, and
 * then the place in the world: the outcome is the same in any order.
 */
public final class Alone {
   private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.alone", "true"));
   private static final ThreadLocal<Alone> NOW = new ThreadLocal<>();
   private static final Map<ChunkGenerator, Map<PlacedFeature, Boolean>> LAST = new WeakHashMap<>();

   /** On chunks still being made: their ground before anything grew, and whose things stand on it now. */
   public interface Ground {
      Bare farland$bare();
   }

   public static final class Bare {
      final Int2ObjectOpenHashMap<BlockState> was = new Int2ObjectOpenHashMap<>();
      final Int2IntOpenHashMap by = new Int2IntOpenHashMap();
      final int[] high = new int[256];

      public Bare() {
         java.util.Arrays.fill(this.high, Integer.MIN_VALUE);
      }

      synchronized BlockState was(int key) {
         return this.was.get(key);
      }

      synchronized void keep(int key, BlockState s) {
         if (this.was.putIfAbsent(key, s) == null && !s.isAir()) {
            this.high[key & 255] = Math.max(this.high[key & 255], key >> 8);
         }
      }
   }

   private final WorldGenRegion region;
   private final int cx;
   private final int cz;
   private final Map<PlacedFeature, Boolean> last;
   private final Long2ObjectLinkedOpenHashMap<BlockState> mine = new Long2ObjectLinkedOpenHashMap<>();
   private final Long2IntOpenHashMap high = new Long2IntOpenHashMap();
   private boolean growing;
   private boolean through;

   private Alone(WorldGenRegion region, ChunkPos pos, Map<PlacedFeature, Boolean> last) {
      this.region = region;
      this.cx = pos.x;
      this.cz = pos.z;
      this.last = last;
      this.high.defaultReturnValue(Integer.MIN_VALUE);
   }

   public static void decorate(ChunkGenerator generator, WorldGenLevel level, ChunkAccess chunk, Runnable original) {
      if (!ON || !(generator instanceof TerraForgedChunkGenerator gen) || !(level instanceof WorldGenRegion region) || level instanceof Field
         || region.getLevel().dimension() != Level.OVERWORLD || NOW.get() != null) {
         original.run();
         return;
      }

      Alone a = new Alone(region, chunk.getPos(), last(gen));
      NOW.set(a);
      try {
         original.run();
         a.flush();
      } finally {
         NOW.remove();
      }
   }

   private static synchronized Map<PlacedFeature, Boolean> last(TerraForgedChunkGenerator gen) {
      return LAST.computeIfAbsent(gen, g -> {
         Map<PlacedFeature, Boolean> out = new IdentityHashMap<>();
         try {
            var steps = stilllife.ftfbridge.FarGround.features(gen);
            int top = GenerationStep.Decoration.TOP_LAYER_MODIFICATION.ordinal();
            if (steps.size() > top) {
               steps.get(top).features().forEach(f -> out.put(f, true));
            }
         } catch (ReflectiveOperationException | RuntimeException e) {
            Farland.LOG.warn("[farland] no order of features", e);
         }

         return out;
      });
   }

   public static boolean grow(PlacedFeature f, java.util.function.BooleanSupplier original) {
      Alone a = NOW.get();
      if (a == null) {
         return original.getAsBoolean();
      }

      if (a.last.containsKey(f)) {
         // snow lies on everything that stands there, whoever grew it
         a.flush();
         return original.getAsBoolean();
      }

      a.growing = true;
      try {
         return original.getAsBoolean();
      } finally {
         a.growing = false;
      }
   }

   /** The one that is growing on this region now, or null. */
   public static Alone on(Object region) {
      Alone a = NOW.get();
      return a != null && a.region == region && !a.through ? a : null;
   }

   private Bare bare(int x, int z) {
      return this.region.getChunk(x >> 4, z >> 4) instanceof ProtoChunk p && !(p instanceof ImposterProtoChunk) ? ((Ground)p).farland$bare() : null;
   }

   /** What it sees there; null: what is there. */
   public BlockState at(BlockPos p) {
      BlockState s = this.mine.get(p.asLong());
      if (s != null || !this.growing) {
         return s;
      }

      Bare b = this.bare(p.getX(), p.getZ());
      return b == null ? null : b.was(Plot.key(p.getX(), p.getY(), p.getZ()));
   }

   private static long column(int x, int z) {
      return (long)x << 32 | z & 0xFFFFFFFFL;
   }

   /** True: held back. */
   public boolean set(BlockPos p, BlockState s) {
      if (!this.growing) {
         // a building: stands at once, for everyone
         this.mine.remove(p.asLong());
         Bare b = this.bare(p.getX(), p.getZ());
         if (b != null) {
            synchronized (b) {
               int key = Plot.key(p.getX(), p.getY(), p.getZ());
               b.was.remove(key);
               b.by.remove(key);
            }
         }

         return false;
      }

      if (!this.region.ensureCanWrite(p) || this.region.isOutsideBuildHeight(p)) {
         return false;
      }

      long at = p.asLong();
      this.mine.put(at, s);
      long c = column(p.getX(), p.getZ());
      if (p.getY() > this.high.get(c)) {
         this.high.put(c, p.getY());
      }

      if (s.hasBlockEntity()) {
         // it is filled right after (chests, hives): must be there
         this.write(p, s);
      }

      return true;
   }

   public int height(Heightmap.Types type, int x, int z, int real) {
      if (!this.growing || type == Heightmap.Types.WORLD_SURFACE_WG || type == Heightmap.Types.OCEAN_FLOOR_WG) {
         return real;
      }

      Bare b = this.bare(x, z);
      int y = Math.max(real - 1, this.high.get(column(x, z)));
      if (b != null) {
         y = Math.max(y, b.high[(z & 15) << 4 | x & 15]);
      }

      BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
      int min = this.region.getMinBuildHeight();
      while (y >= min && !type.isOpaque().test(this.region.getBlockState(at.set(x, y, z)))) {
         y--;
      }

      return y + 1;
   }

   private void flush() {
      if (this.mine.isEmpty()) {
         return;
      }

      BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
      for (Long2ObjectMap.Entry<BlockState> e : this.mine.long2ObjectEntrySet()) {
         if (!e.getValue().hasBlockEntity()) {
            this.write(p.set(e.getLongKey()), e.getValue());
         }
      }

      this.mine.clear();
      this.high.clear();
   }

   private void write(BlockPos p, BlockState s) {
      Bare b = this.bare(p.getX(), p.getZ());
      this.through = true;
      try {
         if (b == null) {
            this.region.setBlock(p, s, 2, 512);
            return;
         }

         synchronized (b) {
            int key = Plot.key(p.getX(), p.getY(), p.getZ());
            BlockState there = this.region.getBlockState(p);
            // place in the world, seen from the chunk the block is in: 1..9, 0 nobody
            int me = 1 + this.cx - (p.getX() >> 4) + 1 + (this.cz - (p.getZ() >> 4) + 1) * 3;
            int by = b.by.get(key);
            if (by != 0 && by != me) {
               int more = Integer.compare(Woods.rank(s), Woods.rank(there));
               if (more < 0 || more == 0 && me < by) {
                  return;
               }
            }

            b.keep(key, there);
            b.by.put(key, me);
            if (there != s) {
               this.region.setBlock(p, s, 2, 512);
            }
         }
      } finally {
         this.through = false;
      }
   }
}
