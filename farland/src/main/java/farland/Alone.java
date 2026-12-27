package farland;

import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.LookupScope;
import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap.Entry;
import it.unimi.dsi.fastutil.objects.ObjectBidirectionalIterator;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.FeatureSorter.StepFeatureData;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.GenerationStep.Decoration;
import net.minecraft.world.level.levelgen.Heightmap.Types;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.jetbrains.annotations.Nullable;
import stilllife.ftfbridge.FarGround;

public final class Alone {
   private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.alone", "true"));
   private static final ThreadLocal<Alone> NOW = new ThreadLocal<>();
   private static final Map<ChunkGenerator, Map<PlacedFeature, Boolean>> LAST = new WeakHashMap<>();
   private final WorldGenRegion region;
   private final int cx;
   private final int cz;
   private final Map<PlacedFeature, Boolean> last;
   private final Long2ObjectLinkedOpenHashMap<BlockState> mine = new Long2ObjectLinkedOpenHashMap();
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

   @Nullable
   public static LookupScope settled(ChunkGenerator generator) {
      if (ON && generator instanceof TerraForgedChunkGenerator gen && !gen.generatorContext().isEmpty()) {
         GeneratorContext ctx = (GeneratorContext)gen.generatorContext().get();
         if (ctx.filteredChunkCache == null) {
            return null;
         }

         return CellSampler.pushLookupOverride(ctx.lookup, (x, z, climate) -> {
            Cell[] cells = ctx.filteredChunkCache.getFilteredChunk(x >> 4, z >> 4);
            return cells == null ? null : cells[(z & 15) * 16 + (x & 15)];
         });
      }

      return null;
   }

   public static void decorate(ChunkGenerator generator, WorldGenLevel level, ChunkAccess chunk, Runnable original) {
      if (ON
         && generator instanceof TerraForgedChunkGenerator gen
         && level instanceof WorldGenRegion region
         && !(level instanceof Field)
         && region.getLevel().dimension() == Level.OVERWORLD
         && NOW.get() == null) {
         Alone a = new Alone(region, chunk.getPos(), last(gen));
         NOW.set(a);

         try {
            original.run();
            a.flush();
         } finally {
            NOW.remove();
         }

         return;
      }

      original.run();
   }

   private static synchronized Map<PlacedFeature, Boolean> last(TerraForgedChunkGenerator gen) {
      return LAST.computeIfAbsent(gen, g -> {
         Map<PlacedFeature, Boolean> out = new IdentityHashMap<>();

         try {
            List<StepFeatureData> steps = FarGround.features(gen);
            int top = Decoration.TOP_LAYER_MODIFICATION.ordinal();
            if (steps.size() > top) {
               steps.get(top).features().forEach(f -> out.put(f, true));
            }
         } catch (RuntimeException | ReflectiveOperationException var5) {
            Farland.LOG.warn("[farland] no order of features", var5);
         }

         return out;
      });
   }

   public static boolean grow(PlacedFeature f, BooleanSupplier original) {
      Alone a = NOW.get();
      if (a == null) {
         return original.getAsBoolean();
      } else if (a.last.containsKey(f)) {
         a.flush();
         return original.getAsBoolean();
      } else {
         a.growing = true;

         boolean var3;
         try {
            var3 = original.getAsBoolean();
         } finally {
            a.growing = false;
         }

         return var3;
      }
   }

   public static Alone on(Object region) {
      Alone a = NOW.get();
      return a != null && a.region == region && !a.through ? a : null;
   }

   private Alone.Bare bare(int x, int z) {
      if (this.region.getChunk(x >> 4, z >> 4) instanceof ProtoChunk p && !(p instanceof ImposterProtoChunk)) {
         return ((Alone.Ground)p).farland$bare();
      }

      return null;
   }

   public BlockState at(BlockPos p) {
      BlockState s = (BlockState)this.mine.get(p.asLong());
      if (s == null && this.growing) {
         Alone.Bare b = this.bare(p.getX(), p.getZ());
         return b == null ? null : b.was(Plot.key(p.getX(), p.getY(), p.getZ()));
      } else {
         return s;
      }
   }

   private static long column(int x, int z) {
      return (long)x << 32 | (long)z & 4294967295L;
   }

   public boolean set(BlockPos p, BlockState s) {
      if (!this.growing) {
         this.mine.remove(p.asLong());
         Alone.Bare b = this.bare(p.getX(), p.getZ());
         if (b != null) {
            synchronized (b) {
               int key = Plot.key(p.getX(), p.getY(), p.getZ());
               b.was.remove(key);
               b.by.remove(key);
            }
         }

         return false;
      } else if (this.region.ensureCanWrite(p) && !this.region.isOutsideBuildHeight(p)) {
         long at = p.asLong();
         this.mine.put(at, s);
         long c = column(p.getX(), p.getZ());
         if (p.getY() > this.high.get(c)) {
            this.high.put(c, p.getY());
         }

         if (s.hasBlockEntity()) {
            this.write(p, s);
         }

         return true;
      } else {
         return false;
      }
   }

   public int height(Types type, int x, int z, int real) {
      if (this.growing && type != Types.WORLD_SURFACE_WG && type != Types.OCEAN_FLOOR_WG) {
         Alone.Bare b = this.bare(x, z);
         int y = Math.max(real - 1, this.high.get(column(x, z)));
         if (b != null) {
            y = Math.max(y, b.high[(z & 15) << 4 | x & 15]);
         }

         MutableBlockPos at = new MutableBlockPos();
         int min = this.region.getMinBuildHeight();

         while (y >= min && !type.isOpaque().test(this.region.getBlockState(at.set(x, y, z)))) {
            y--;
         }

         return y + 1;
      } else {
         return real;
      }
   }

   private void flush() {
      if (!this.mine.isEmpty()) {
         MutableBlockPos p = new MutableBlockPos();
         ObjectBidirectionalIterator var2 = this.mine.long2ObjectEntrySet().iterator();

         while (var2.hasNext()) {
            Entry<BlockState> e = (Entry<BlockState>)var2.next();
            if (!((BlockState)e.getValue()).hasBlockEntity()) {
               this.write(p.set(e.getLongKey()), (BlockState)e.getValue());
            }
         }

         this.mine.clear();
         this.high.clear();
      }
   }

   private void write(BlockPos p, BlockState s) {
      Alone.Bare b = this.bare(p.getX(), p.getZ());
      this.through = true;

      try {
         if (b == null) {
            this.region.setBlock(p, s, 2, 512);
            return;
         }

         synchronized (b) {
            int key = Plot.key(p.getX(), p.getY(), p.getZ());
            BlockState there = this.region.getBlockState(p);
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

   public static final class Bare {
      final Int2ObjectOpenHashMap<BlockState> was = new Int2ObjectOpenHashMap();
      final Int2IntOpenHashMap by = new Int2IntOpenHashMap();
      final int[] high = new int[256];

      public Bare() {
         Arrays.fill(this.high, Integer.MIN_VALUE);
      }

      synchronized BlockState was(int key) {
         return (BlockState)this.was.get(key);
      }

      synchronized void keep(int key, BlockState s) {
         if (this.was.putIfAbsent(key, s) == null && !s.isAir()) {
            this.high[key & 0xFF] = Math.max(this.high[key & 0xFF], key >> 8);
         }
      }
   }

   public interface Ground {
      Alone.Bare farland$bare();
   }
}
