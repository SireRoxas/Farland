package stilllife.ftfbridge;

import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.cell.heightmap.Levels;
import etcodehome.freeterraforged.world.worldgen.cell.rivermap.ContinentalHydrology;
import etcodehome.freeterraforged.world.worldgen.feature.ColumnDecorator;
import etcodehome.freeterraforged.world.worldgen.feature.ScreeFeature;
import etcodehome.freeterraforged.world.worldgen.runtime.TerraForgedChunkGenerator;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;

/**
 * Real ground for distant-terrain mods. A generator's base column is bare stone: surface rules only run on whole chunks. SeedGen
 * Vulkanite draws its far land from those columns, so everything it has not surveyed is gray. For its threads only, the top
 * of the column gets what the world's own surface rules (and Lifeforged's regional rock) would put there.
 */
public final class FarGround {
   private static final boolean ON = !"false".equals(System.getProperty("stilllife_ftf_bridge.far_ground"));
   // the top block and the one under it always, deeper (rock layers) where a slope shows it
   private static final int DEPTH = 2;
   private static final int DEEPEST = 48;
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   private static final ThreadLocal<Column> COLUMN = new ThreadLocal<>();
   private static final int KEEP = 0;
   private static final int ROCK = 1;
   private static final int SNOW = 2;
   private static final int DIRT = 3;
   static double SNOW_FROM = 0.0;
   private static volatile boolean broken;
   private static volatile boolean said;

   /** Blocks per far block up to which tiles are made from the eroded land, as real chunks are. */
   private static final int EXACT_STEP = Integer.getInteger(StillLifeFtfBridge.MOD_ID + ".far_exact_step", 4);
   private static final ThreadLocal<Tile> TILE = ThreadLocal.withInitial(Tile::new);
   private static final int BIOMES = 1 << 18;
   private static final int COLUMNS = 1 << 16;
   private static volatile Kept kept;

   private FarGround() {
   }

   /**
    * For Farland: from here to end() this thread reads the land with {@link #at} as the game makes it (whole: with the game's
    * own passes, chunk by chunk) or, not exact, one column at a time with {@link #coarse}. False: not one of these worlds.
    */
   public static boolean open(ServerLevel level, TerraForgedChunkGenerator gen, RandomState random, boolean exact) {
      end();
      if (gen.generatorContext().isEmpty()) {
         return false;
      }

      Column c = COLUMN.get();
      if (c == null || c.level != level || c.random != random || c.gen != gen) {
         COLUMN.set(new Column(gen, level, random));
      }

      if (exact) {
         exact(gen);
         whole();
         return TILE.get().kept != null;
      }

      return true;
   }

   /**
    * The ground under deep water of a far chunk, found from just over it: from the surface down it is water all the way, and
    * looking at each block of it for each column was the most work of all far sea. MIN_VALUE: look as always.
    */
   public static int bed(net.minecraft.world.level.WorldGenLevel level, int x, int z) {
      return level instanceof FarStand s ? s.bed(x, z) : Integer.MIN_VALUE;
   }

   public static Ground at(int x, int z) {
      return groundAt(x, z);
   }

   public static Ground coarse(int x, int z) {
      Column c = COLUMN.get();
      return StillLifeClimateBridge.withoutErosion(() -> c.ground(0L, x, z, false));
   }

   /** For Farland, after open(.., false): n columns each way of a coarse tile are about to be asked for. */
   public static void sheet(int x0, int z0, int step, int n) {
      Column c = COLUMN.get();
      GeneratorContext ctx = SHEETS && c != null ? c.gen.generatorContext().orElse(null) : null;
      if (ctx != null) {
         c.step = step;
         FarCells.open(ctx, x0, z0, step, n);
         QUICK.set(Boolean.TRUE);
      }
   }

   private static final boolean SHEETS = !"false".equals(System.getProperty("stilllife_ftf_bridge.far_sheets")) && Inner.LINE != null;
   private static final ThreadLocal<Boolean> QUICK = Inner.QUICK;

   /** Parts of the climate that are not open to others. */
   private static final class Inner {
      static final ThreadLocal<Boolean> QUICK;
      static final java.lang.invoke.MethodHandle LINE;
      static final java.lang.invoke.MethodHandle ACTIVE;

      static {
         ThreadLocal<Boolean> quick = null;
         java.lang.invoke.MethodHandle line = null;
         java.lang.invoke.MethodHandle active = null;
         try {
            var in = java.lang.invoke.MethodHandles.privateLookupIn(StillLifeClimateBridge.class, java.lang.invoke.MethodHandles.lookup());
            java.lang.reflect.Field q = StillLifeClimateBridge.class.getDeclaredField("QUICK_HEIGHTS");
            q.setAccessible(true);
            @SuppressWarnings("unchecked")
            ThreadLocal<Boolean> is = (ThreadLocal<Boolean>)q.get(null);
            quick = is;
            for (java.lang.reflect.Method m : StillLifeClimateBridge.class.getDeclaredMethods()) {
               if (m.getName().equals("lineHeight") && m.getParameterCount() == 4) {
                  m.setAccessible(true);
                  line = in.unreflect(m).asType(java.lang.invoke.MethodType.methodType(double.class, Object.class, int.class, int.class, boolean.class));
               }
            }

            java.lang.reflect.Field a = StillLifeClimateBridge.class.getDeclaredField("active");
            a.setAccessible(true);
            active = in.unreflectGetter(a).asType(java.lang.invoke.MethodType.methodType(Object.class));
         } catch (ReflectiveOperationException | RuntimeException e) {
            StillLifeFtfBridge.LOG.info("[{}] distant ground: far tiles column by column ({})", StillLifeFtfBridge.MOD_ID, e.toString());
            line = null;
         }

         QUICK = quick;
         LINE = active == null ? null : line;
         ACTIVE = active;
      }
   }

   /** How far over the snow line a far block is: the line of its own four blocks, not evened out between four of them. */
   private static double overLine(int x, int y, int z) {
      try {
         Object world = Inner.ACTIVE.invokeExact();
         return world == null ? Double.NaN : (y - (double)Inner.LINE.invokeExact(world, x >> 2, z >> 2, true)) / StillLifeClimateBridge.verticalScale();
      } catch (Throwable e) {
         return StillLifeClimateBridge.snowLineDistance(x, y, z);
      }
   }

   public static void tellCells() {
      FarCells.tell();
   }

   /** The rock a cliff shows there. */
   public static BlockState rockAt(int x, int y, int z) {
      Column c = COLUMN.get();
      c.rock(x, z);
      return GroundCover.surfaceRock(c.level.getSeed(), x, y, z, STONE);
   }

   /** The land of a place for the plants of a near tile: SeedGen Vulkanite asks thousands of times per chunk. Null: not a near tile. */
   static Ground groundAt(int x, int z) {
      Tile t = TILE.get();
      if (t.kept == null) {
         return null;
      }

      int slot = (z & 63) << 6 | x & 63;
      long key = ChunkPos.asLong(x, z);
      Ground g = t.window[slot];
      if (g == null || g.key != key || t.windowOf != t.kept || t.windowWhole != t.whole) {
         if (t.windowOf != t.kept || t.windowWhole != t.whole) {
            java.util.Arrays.fill(t.window, null);
            t.windowOf = t.kept;
            t.windowWhole = t.whole;
         }

         Column c = column(t.kept);
         g = c == null ? null : c.known(t.kept, x, z);
         t.window[slot] = g;
      }

      return g;
   }

   private static Column column(Kept k) {
      Column c = COLUMN.get();
      return c != null && c.gen == k.generator ? c : null;
   }

   private static final class Tile {
      /** The ground is wanted as the game makes it, whole chunks at a time: for real plants. */
      boolean whole;
      final Ground[] window = new Ground[4096];
      Kept windowOf;
      boolean windowWhole;
      etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.LookupScope exact;
      Kept kept;
   }

   private record BiomeAt(long key, Holder<Biome> biome) {
   }

   /** A column: its ground's height, the water over it, the blocks from the ground down as plants find them, and as they end up. */
   public record Ground(long key, int y, int top, BlockState[] under, BlockState[] drawn) {
   }

   private record Chunk(long key, Ground[] columns) {
   }

   /** Lifeforged's mountain snow for one chunk, decided as MountainSnow.chunk does: per column whether snow is its ground, and how far down. */
   private record Snow(long key, byte[] ground) {
   }

   private static final byte SNOW_UNKNOWN = -1;

   /** What the threads that draw have worked out already: a place's biome is asked for dozens of times. All of it from the eroded land. */
   private static final class Kept {
      final Object generator;
      final java.util.concurrent.atomic.AtomicReferenceArray<BiomeAt> biomes = new java.util.concurrent.atomic.AtomicReferenceArray<>(BIOMES);
      final java.util.concurrent.atomic.AtomicReferenceArray<Ground> grounds = new java.util.concurrent.atomic.AtomicReferenceArray<>(COLUMNS);
      final java.util.concurrent.atomic.AtomicReferenceArray<Chunk> chunks = new java.util.concurrent.atomic.AtomicReferenceArray<>(Runtime.getRuntime().maxMemory() > 8L << 30 ? 1 << 14 : Runtime.getRuntime().maxMemory() > 3L << 30 ? 1 << 12 : 1 << 11);
      final java.util.concurrent.atomic.AtomicReferenceArray<Snow> snows = new java.util.concurrent.atomic.AtomicReferenceArray<>(1 << 12);

      Kept(Object generator) {
         this.generator = generator;
      }
   }

   private static Kept kept(Object generator) {
      Kept k = kept;
      if (k == null || k.generator != generator) {
         synchronized (FarGround.class) {
            k = kept;
            if (k == null || k.generator != generator) {
               kept = k = new Kept(generator);
            }
         }
      }

      return k;
   }

   private static java.lang.reflect.Field stepOf;

   /** A tile begins on this thread. Near ones read the eroded land for everything, once per 64 blocks. */
   public static void begin(Object engine, Object tile, boolean near) {
      Tile t = TILE.get();
      end();
      if (!near || !ours(engine)) {
         return;
      }

      try {
         java.lang.reflect.Field f = stepOf;
         if (f == null) {
            f = tile.getClass().getField("fZtzNFABfO");
            stepOf = f;
         }

         if (f.getInt(tile) > EXACT_STEP || !(generator(engine) instanceof TerraForgedChunkGenerator gen)) {
            return;
         }

         exact(gen);
      } catch (ReflectiveOperationException | RuntimeException e) {
         // some other version of it: the quick heights do
      }
   }

   public static void exact(TerraForgedChunkGenerator gen) {
      GeneratorContext ctx = gen.generatorContext().orElse(null);
      if (ctx == null || ctx.filteredChunkCache == null) {
         return;
      }

      Tile t = TILE.get();
      t.exact = etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.pushLookupOverride(ctx.lookup, (x, z, climate) -> {
         Cell[] cells = ctx.filteredChunkCache.getFilteredChunk(x >> 4, z >> 4);
         return cells == null ? null : cells[(z & 15) * 16 + (x & 15)];
      });
      t.kept = kept(gen);
   }

   /** From here to end() the ground comes from the game's own passes. */
   public static void whole() {
      TILE.get().whole = true;
   }

   public static void end() {
      if (SHEETS) {
         FarCells.close();
         QUICK.set(Boolean.FALSE);
         Column c = COLUMN.get();
         if (c != null) {
            c.step = 0;
         }
      }

      Tile t = TILE.get();
      if (t.exact != null) {
         try {
            t.exact.close();
         } catch (RuntimeException e) {
            // left open by a tile that failed
         }

         t.exact = null;
         t.kept = null;
         t.whole = false;
      }
   }

   /** The biome of a place as worked out before, on a thread drawing a near tile; null: not known (keep it with keepBiome). */
   public static Holder<Biome> keptBiome(int qx, int qy, int qz) {
      Kept k = TILE.get().kept;
      if (k == null) {
         return null;
      }

      long key = BlockPos.asLong(qx, qy, qz);
      BiomeAt b = k.biomes.get((int)it.unimi.dsi.fastutil.HashCommon.mix(key) & BIOMES - 1);
      return b != null && b.key == key ? b.biome : null;
   }

   public static void keepBiome(int qx, int qy, int qz, Holder<Biome> biome) {
      Kept k = TILE.get().kept;
      if (k != null) {
         long key = BlockPos.asLong(qx, qy, qz);
         k.biomes.set((int)it.unimi.dsi.fastutil.HashCommon.mix(key) & BIOMES - 1, new BiomeAt(key, biome));
      }
   }

   /** The far column for SeedGen Vulkanite's tile threads, or null: then the generator works the column out as always. */
   public static NoiseColumn column(Object generator, int x, int z, Object height, RandomState random) {
      if (!ON || broken || !(generator instanceof TerraForgedChunkGenerator gen) || !(height instanceof ServerLevel level)) {
         return null;
      }

      // only the threads that draw: its threads that make real chunks need the real column
      String thread = Thread.currentThread().getName();
      if (!thread.startsWith("SGVulkanite far worker") && !thread.startsWith("SGVulkanite worker") && !thread.startsWith("SGVulkanite generator setup")) {
         return null;
      }

      try {
         if (gen.generatorContext().isEmpty()) {
            return null;
         }

         Column c = COLUMN.get();
         if (c == null || c.level != level || c.random != random || c.gen != gen) {
            c = new Column(gen, level, random);
            COLUMN.set(c);
            if (!said) {
               said = true;
               StillLifeFtfBridge.LOG.info("[{}] distant ground: SeedGen Vulkanite's far land gets this world's real ground blocks", StillLifeFtfBridge.MOD_ID);
            }
         }

         // the snow line asks for terrain heights: exact ones erode the whole region around each place, seconds per far tile
         Column col = c;
         if (TILE.get().kept != null) {
            return col.kept(TILE.get().kept, x, z);
         }

         return StillLifeClimateBridge.withoutErosion(() -> col.build(x, z));
      } catch (Throwable t) {
         broken = true;
         StillLifeFtfBridge.LOG.error("[{}] distant ground does not work here; far land stays bare stone", StillLifeFtfBridge.MOD_ID, t);
         return null;
      }
   }

   /** How many blocks apart SeedGen Vulkanite looks up biome and ground for tiles with this many blocks per column (its own: 16 and up). */
   public static int grid(int step) {
      return !ON || broken ? 0 : step * 2;
   }

   /** Blocks per far block up to which plants are the real ones: 1, 2 or 4. */
   public static final int PLANT_STEP = Integer.getInteger(StillLifeFtfBridge.MOD_ID + ".far_plants_step", 2);

   private interface Maker {
      Object make(Class<?> type) throws ReflectiveOperationException;
   }

   private static void fill(Object engine, String name, String option, Maker maker) {
      if (!Boolean.parseBoolean(System.getProperty(StillLifeFtfBridge.MOD_ID + "." + option, "true"))) {
         return;
      }

      try {
         java.lang.reflect.Field f = engine.getClass().getDeclaredField(name);
         f.setAccessible(true);
         if (f.get(engine) == null) {
            f.set(engine, maker.make(f.getType()));
            StillLifeFtfBridge.LOG.info("[{}] distant ground: {} on", StillLifeFtfBridge.MOD_ID, option);
         }
      } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
         StillLifeFtfBridge.LOG.warn("[{}] distant ground: no {}", StillLifeFtfBridge.MOD_ID, option, e);
      }
   }

   /** A feature's place in this list seeds its dice. FreeTerraForged decorates by its own list, not the generator's inherited one. */
   static Object featureSteps(Object generator) throws ReflectiveOperationException {
      Class<?> facet = Class.forName("etcodehome.freeterraforged.world.worldgen.runtime.WorldgenFacet", true, generator.getClass().getClassLoader());
      java.lang.reflect.Method state = generator.getClass().getDeclaredMethod("requireState", facet);
      state.setAccessible(true);
      Object stage = state.invoke(generator, facet.getField("PLACED_FEATURES").get(null));
      java.lang.reflect.Method plan = stage.getClass().getDeclaredMethod("biomeDecorationPlan");
      plan.setAccessible(true);
      return ((etcodehome.freeterraforged.world.worldgen.runtime.BiomeDecorationPlan)plan.invoke(stage)).featureSteps();
   }

   /** What the game decorates chunks with, without what never shows above ground. */
   public static List<net.minecraft.world.level.biome.FeatureSorter.StepFeatureData> features(TerraForgedChunkGenerator gen) throws ReflectiveOperationException {
      return seen((List<?>)featureSteps(gen));
   }

   /** The same lists and numbers (dice are thrown by number), without what never shows above ground: a number below 0 is passed over. */
   private static List<net.minecraft.world.level.biome.FeatureSorter.StepFeatureData> seen(List<?> steps) {
      List<net.minecraft.world.level.biome.FeatureSorter.StepFeatureData> out = new java.util.ArrayList<>();
      for (Object o : steps) {
         var step = (net.minecraft.world.level.biome.FeatureSorter.StepFeatureData)o;
         java.util.Set<net.minecraft.world.level.levelgen.placement.PlacedFeature> buried = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
         for (var f : step.features()) {
            if (buried(f)) {
               buried.add(f);
            }
         }

         out.add(new net.minecraft.world.level.biome.FeatureSorter.StepFeatureData(step.features(), f -> buried.contains(f) ? -1 : step.indexMapping().applyAsInt(f)));
      }

      return out;
   }

   private static boolean buried(net.minecraft.world.level.levelgen.placement.PlacedFeature placed) {
      ConfiguredFeature<?, ?> f = placed.feature().value();
      if (f.config() instanceof net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration
         || f.feature() instanceof net.minecraft.world.level.levelgen.feature.GeodeFeature
         || f.feature() instanceof net.minecraft.world.level.levelgen.feature.MonsterRoomFeature
         || f.feature() instanceof net.minecraft.world.level.levelgen.feature.FossilFeature
         || f.feature() instanceof net.minecraft.world.level.levelgen.feature.SpringFeature
         || f.feature() instanceof net.minecraft.world.level.levelgen.feature.UnderwaterMagmaFeature
         || f.feature() instanceof ScreeFeature || f.feature().getClass().getSimpleName().equals("RiverGasketFeature")) {
         return true;
      }

      boolean scan = false;
      boolean range = false;
      for (var m : placed.placement()) {
         if (m instanceof net.minecraft.world.level.levelgen.placement.SurfaceRelativeThresholdFilter) {
            return true;
         }

         scan |= m instanceof net.minecraft.world.level.levelgen.placement.EnvironmentScanPlacement;
         range |= m instanceof net.minecraft.world.level.levelgen.placement.HeightRangePlacement;
      }

      return scan && range;
   }

   static net.minecraft.server.level.ServerLevel level(Object engine) throws ReflectiveOperationException {
      return (net.minecraft.server.level.ServerLevel)of(engine, net.minecraft.server.level.ServerLevel.class);
   }

   static net.minecraft.world.level.chunk.ChunkGenerator generator(Object engine) throws ReflectiveOperationException {
      return (net.minecraft.world.level.chunk.ChunkGenerator)of(engine, net.minecraft.world.level.chunk.ChunkGenerator.class);
   }

   private static Object of(Object engine, Class<?> type) throws ReflectiveOperationException {
      for (java.lang.reflect.Field f : engine.getClass().getDeclaredFields()) {
         if (f.getType() == type) {
            f.setAccessible(true);
            return f.get(engine);
         }
      }

      throw new NoSuchFieldException(type.getName());
   }

   /** FreeTerraForged says a height one block below the ground it builds (97 in 100 places); water is where it says. */
   public static int built(
      net.minecraft.world.level.chunk.ChunkGenerator generator, int x, int z, Heightmap.Types type, net.minecraft.world.level.LevelHeightAccessor level, RandomState random, int said
   ) {
      if (!ON || !(generator instanceof TerraForgedChunkGenerator gen)) {
         return said;
      }

      int floor = type == Heightmap.Types.OCEAN_FLOOR_WG ? said : gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, random);
      return Math.max(said, floor + 1);
   }

   private static volatile Object lastEngine;

   /** Whether this engine draws one of FreeTerraForged's worlds. */
   public static boolean ours(Object engine) {
      if (engine == lastEngine) {
         return true;
      }

      try {
         if (ON && generator(engine) instanceof TerraForgedChunkGenerator) {
            lastEngine = engine;
            return true;
         }
      } catch (ReflectiveOperationException | RuntimeException e) {
         // some other version of it
      }

      return false;
   }

   /** Columns are cheap here (see column), so near tiles may ask for one per place instead of one per patch. */
   public static void wholeColumns(Object engine) {
      if (!ON) {
         return;
      }

      try {
         if (ours(engine)) {
            java.lang.reflect.Field patches = engine.getClass().getDeclaredField("fwSyxSQtye");
            patches.setAccessible(true);
            if (patches.getType() == boolean.class) {
               patches.setBoolean(engine, false);
            }

            fill(engine, "decoration", "far_plants", type -> {
               Object plants = type.getConstructor(net.minecraft.server.level.ServerLevel.class, net.minecraft.world.level.chunk.ChunkGenerator.class, java.util.Set.class)
                  .newInstance(level(engine), generator(engine), java.util.Set.of(
                     // bare rock on steep slopes; podzol, moss, soil and snow patches: also what trees find under them
                     net.minecraft.world.level.levelgen.GenerationStep.Decoration.RAW_GENERATION.ordinal(),
                     net.minecraft.world.level.levelgen.GenerationStep.Decoration.UNDERGROUND_ORES.ordinal(),
                     net.minecraft.world.level.levelgen.GenerationStep.Decoration.FLUID_SPRINGS.ordinal(),
                     net.minecraft.world.level.levelgen.GenerationStep.Decoration.LOCAL_MODIFICATIONS.ordinal(),
                     net.minecraft.world.level.levelgen.GenerationStep.Decoration.VEGETAL_DECORATION.ordinal(),
                     net.minecraft.world.level.levelgen.GenerationStep.Decoration.TOP_LAYER_MODIFICATION.ordinal()));
               for (java.lang.reflect.Field f : type.getDeclaredFields()) {
                  if (f.getType() == java.util.List.class) {
                     f.setAccessible(true);
                     f.set(plants, seen((List<?>)featureSteps(generator(engine))));
                  }
               }

               return plants;
            });
            fill(engine, "flatStructures", "far_structures", type -> type.getEnclosingClass()
               .getMethod("readAll", net.minecraft.server.level.ServerLevel.class, net.minecraft.world.level.chunk.ChunkGenerator.class)
               .invoke(null, level(engine), generator(engine)));
         }
      } catch (ReflectiveOperationException | RuntimeException e) {
         StillLifeFtfBridge.LOG.info("[{}] distant ground: no near detail with this version of SeedGen Vulkanite ({})", StillLifeFtfBridge.MOD_ID, e.toString());
      }
   }

   /** Ground made of slabs (Terrain Slabs, its add-ons and Tweaks and Trinkets, which all use its names). */
   public static boolean groundSlab(BlockState state) {
      return state.getBlock() instanceof net.minecraft.world.level.block.SlabBlock
         || net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace().startsWith("terrain_slabs");
   }

   private static final class Column {
      final TerraForgedChunkGenerator gen;
      final ServerLevel level;
      final RandomState random;
      final Around chunk;
      final SurfaceRules.Context context;
      final SurfaceRules.SurfaceRule rule;
      private final ScreeFeature.Config scree;
      /** Blocks per far block of the tile that is drawn, if it is prepared as a whole. */
      int step;
      private final BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
      private final int snowPossible;
      private final Cell cell = new Cell();
      private long biomeKey = Long.MIN_VALUE;
      private int snowDeep = 1;
      private Holder<Biome> biome;

      Column(TerraForgedChunkGenerator gen, ServerLevel level, RandomState random) {
         this.gen = gen;
         this.level = level;
         this.random = random;
         NoiseGeneratorSettings settings = gen.generatorSettings().value();
         Registry<Biome> biomes = level.registryAccess().registryOrThrow(Registries.BIOME);
         this.chunk = new Around(biomes);
         Aquifer.FluidStatus none = new Aquifer.FluidStatus(level.getMinBuildHeight(), Blocks.AIR.defaultBlockState());
         NoiseChunk noise = new NoiseChunk(1, random, 0, 0, settings.noiseSettings().clampToHeightAccessor(level),
            DensityFunctions.BeardifierMarker.INSTANCE, settings, (px, py, pz) -> none, Blender.empty()) {
            // only the top of a column is asked for, so it is always above the estimated surface
            @Override
            public int preliminarySurfaceLevel(int px, int pz) {
               return level.getMinBuildHeight();
            }
         };
         this.context = new SurfaceRules.Context(random.surfaceSystem(), random, this.chunk, noise, this::biomeAt, biomes,
            new WorldGenerationContext(gen, level));
         if (FarCrater.HERE) {
            this.steep();
         }

         SurfaceRules.RuleSource root = gen.plan().flatMap(p -> p.surface().root()).orElseGet(settings::surfaceRule);
         this.rule = root.apply(this.context);
         this.snowPossible = level.getSeaLevel() + 110;
         this.scree = level.registryAccess().registryOrThrow(Registries.CONFIGURED_FEATURE).stream()
            .filter(f -> f.config() instanceof ScreeFeature.Config).map(f -> (ScreeFeature.Config)f.config()).findFirst().orElse(null);
      }

      /**
       * Since 1.0.0061 FreeTerraForged sees slopes over the borders of chunks. For a chunk without a place of its own it
       * would look two columns inwards there: heights around are at hand, so the borders are as everywhere else.
       */
      private void steep() {
         try {
            java.lang.reflect.Field f = SurfaceRules.Context.class.getDeclaredField("steep");
            f.setAccessible(true);
            Class<?> type = f.getType();
            f.set(this.context, java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) ->
               method.getName().equals("test") ? (Object)this.steepAt(this.context.blockX, this.context.blockZ)
                  : method.getName().equals("hashCode") ? (Object)System.identityHashCode(self) : method.getName().equals("equals") ? (Object)(self == args[0]) : "steep"));
         } catch (ReflectiveOperationException | RuntimeException e) {
            StillLifeFtfBridge.LOG.info("[{}] distant ground: slopes at chunk borders are not exact ({})", StillLifeFtfBridge.MOD_ID, e.toString());
         }
      }

      private int steepX = Integer.MIN_VALUE;
      private int steepZ;
      private boolean steepIs;

      private boolean steepAt(int x, int z) {
         if (x != this.steepX || z != this.steepZ) {
            this.steepX = x;
            this.steepZ = z;
            this.steepIs = this.over(x, z + 1) >= this.over(x, z - 1) + 4 || this.over(x - 1, z) >= this.over(x + 1, z) + 4;
         }

         return this.steepIs;
      }

      private int over(int x, int z) {
         FarCrater.Pit pit = this.pit(x >> 4, z >> 4, TILE.get().whole);
         return pit != null ? pit.high((z & 15) << 4 | x & 15)
            : this.gen.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, this.level, this.random);
      }

      private Blur blurred;
      private FarStand.Stand stand;

      private Holder<Biome> biomeAt(BlockPos p) {
         if (this.blurred != null) {
            // surface rules and features see borders between biomes blurred, not in steps of four blocks
            return this.blurred.at(p);
         }

         int qx = QuartPos.fromBlock(p.getX());
         int qy = QuartPos.fromBlock(p.getY());
         int qz = QuartPos.fromBlock(p.getZ());
         long key = BlockPos.asLong(qx, qy, qz);
         if (key != this.biomeKey || this.biome == null) {
            // not kept from one column to the next: near tiles know more exact ones
            this.biome = this.gen.getBiomeSource().getNoiseBiome(qx, qy, qz, this.random.sampler());
            this.biomeKey = TILE.get().kept == null ? key : Long.MIN_VALUE;
         }

         return this.biome;
      }

      /**
       * FreeTerraForged's land is a height map, so the column needs no terrain noise (milliseconds): stone up to the height
       * the generator reports, which is also where the asker looks for the surface, and the water on it.
       */
      NoiseColumn build(int x, int z) {
         return this.column(this.ground(0L, x, z, false));
      }

      NoiseColumn kept(Kept k, int x, int z) {
         return this.column(this.known(k, x, z));
      }

      Ground known(Kept k, int x, int z) {
         if (TILE.get().whole) {
            long at = ChunkPos.asLong(x >> 4, z >> 4);
            int s = (int)it.unimi.dsi.fastutil.HashCommon.mix(at) & k.chunks.length() - 1;
            Chunk c = k.chunks.get(s);
            if (c == null || c.key != at) {
               c = this.chunk(at, x >> 4, z >> 4);
               k.chunks.set(s, c);
            }

            return c.columns[(z & 15) << 4 | x & 15];
         }

         long key = ChunkPos.asLong(x, z);
         int slot = (int)it.unimi.dsi.fastutil.HashCommon.mix(key) & COLUMNS - 1;
         Ground g = k.grounds.get(slot);
         if (g == null || g.key != key) {
            g = this.ground(key, x, z, true);
            k.grounds.set(slot, g);
         }

         return g;
      }

      private int bed(int x, int z) {
         return this.gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, this.level, this.random);
      }

      private long pitKey = Long.MIN_VALUE;
      private boolean pitNear;
      private FarCrater.Pit pit;

      /** The crater in this chunk, or null. */
      private FarCrater.Pit pit(int cx, int cz, boolean near) {
         if (!FarCrater.HERE) {
            return null;
         }

         long key = ChunkPos.asLong(cx, cz);
         if (key != this.pitKey || near != this.pitNear) {
            this.pit = FarCrater.at(this.level, this.level.registryAccess().registryOrThrow(Registries.BIOME), this.gen.generatorContext().orElse(null), cx, cz, near, this::bed);
            this.pitKey = key;
            this.pitNear = near;
         }

         return this.pit;
      }

      private List<ConfiguredFeature<?, ?>> passes;
      private final FarStand.Land land = new FarStand.Land() {
         @Override
         public int solid(int x, int z) {
            FarCrater.Pit pit = Column.this.pit(x >> 4, z >> 4, true);
            return pit != null ? pit.high((z & 15) << 4 | x & 15) : Column.this.bed(x, z);
         }

         @Override
         public int top(int x, int z) {
            return Math.max(this.solid(x, z), Column.this.gen.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, Column.this.level, Column.this.random) - 1);
         }

         @Override
         public Holder<Biome> biome(int qx, int qy, int qz) {
            return Column.this.gen.getBiomeSource().getNoiseBiome(qx, qy, qz, Column.this.random.sampler());
         }
      };

      private Chunk chunk(long key, int cx, int cz) {
         if (this.passes == null) {
            this.passes = FarStand.passes(this.level);
         }

         FarStand region = new FarStand(this.level, this.level.registryAccess().registryOrThrow(Registries.BIOME), this.land, cx, cz);
         FarStand.Stand stand = region.center();
         int min = this.level.getMinBuildHeight();
         FarCrater.Pit pit = this.pit(cx, cz, true);
         if (pit != null) {
            for (int i = 0; i < 256; i++) {
               for (int k = 0; k < FarStand.HELD; k++) {
                  BlockState s = pit.put(i, stand.solid(i) + FarStand.OVER - k);
                  if (s != null) {
                     stand.held(i)[k] = s;
                  }
               }
            }
         }

         this.blurred = region.blur;
         this.stand = stand;
         try {
            for (int i = 0; i < 256; i++) {
               int x = (cx << 4) + (i & 15);
               int z = (cz << 4) + (i >> 4);
               int y = stand.solid(i);
               int water = stand.top(i) > y ? stand.top(i) + 1 : Integer.MIN_VALUE;
               this.chunk.at(x, z);
               this.context.updateXZ(x, z);
               BlockState[] held = stand.held(i);
               int solid = y - min + 1;
               int depth = Math.min(Math.max(8, this.slopeDepth(x, y, z)), FarStand.HELD - FarStand.OVER);
               for (int d = 0; d < depth && d < solid; d++) {
                  if (pit != null && held[FarStand.OVER + d] != STONE) {
                     // the surface rules leave what is not stone
                     continue;
                  }

                  this.context.updateY(d + 1, solid - d, water, x, y - d, z);
                  BlockState s = this.rule.tryApply(x, y - d, z);
                  if (s != null) {
                     held[FarStand.OVER + d] = s;
                  }
               }
            }

            region.erode(this.gen, this.passes);
            Ground[] out = new Ground[256];
            for (int i = 0; i < 256; i++) {
               int x = (cx << 4) + (i & 15);
               int z = (cz << 4) + (i >> 4);
               int y = stand.solid(i);
               BlockState[] held = stand.held(i);
               int depth = Math.min(FarStand.HELD - FarStand.OVER, Math.max(6, this.slopeDepth(x, y, z)));
               BlockState[] under = java.util.Arrays.copyOfRange(held, FarStand.OVER, FarStand.OVER + depth);
               BlockState[] drawn = under;
               boolean covered = under[0] != STONE;
               for (int d = 0; d < depth; d++) {
                  if (under[d] == STONE && (covered || d >= 3)) {
                     Strata.Column rock = this.rock(x, z);
                     int r = rock == null ? 0 : DeepRock.rock(rock, y - d, 0.0F, 0.0F);
                     if (r != 0) {
                        if (drawn == under) {
                           drawn = under.clone();
                        }

                        drawn[d] = GroundCover.rockBlock(r);
                     }
                  }
               }

               out[i] = new Ground(ChunkPos.asLong(x, z), y, stand.top(i), under, drawn);
            }

            return new Chunk(key, out);
         } finally {
            this.blurred = null;
            this.stand = null;
         }
      }

      private Ground ground(long key, int x, int z, boolean sides) {
         int min = this.level.getMinBuildHeight();
         int max = this.level.getMaxBuildHeight();
         int y = Math.min(max, this.gen.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, this.level, this.random) + 1) - 1;
         int top = Math.max(y, Math.min(max, this.gen.getBaseHeight(x, z, Heightmap.Types.WORLD_SURFACE_WG, this.level, this.random)) - 1);
         FarCrater.Pit pit = this.pit(x >> 4, z >> 4, sides);
         if (pit != null) {
            y = pit.high((z & 15) << 4 | x & 15);
            top = Math.max(y, top);
         }

         BlockState[] under = y < min ? new BlockState[0] : this.dress(x, y, z, top > y ? top + 1 : Integer.MIN_VALUE, sides);
         if (pit != null) {
            for (int d = 0; d < under.length; d++) {
               BlockState s = pit.put((z & 15) << 4 | x & 15, y - d);
               if (s != null && !s.isAir()) {
                  under[d] = s;
               }
            }
         }

         return new Ground(key, y, top, under, under);
      }

      private NoiseColumn column(Ground g) {
         int min = this.level.getMinBuildHeight();
         int y = g.y;
         BlockState[] blocks = new BlockState[this.level.getMaxBuildHeight() - min];
         int land = Math.max(0, y - min + 1);
         java.util.Arrays.fill(blocks, 0, land, STONE);
         int air = land;
         if (g.top > y) {
            air = g.top - min + 1;
            java.util.Arrays.fill(blocks, land, air, this.gen.generatorSettings().value().defaultFluid());
         }

         java.util.Arrays.fill(blocks, air, blocks.length, Blocks.AIR.defaultBlockState());
         for (int d = 0; d < g.drawn.length && y - d >= min; d++) {
            blocks[y - d - min] = g.drawn[d];
         }

         return new NoiseColumn(min, blocks);
      }

      private BlockState[] dress(int x, int y, int z, int water, boolean sides) {
         int min = this.level.getMinBuildHeight();
         this.chunk.at(x, z);
         this.context.updateXZ(x, z);
         int solid = Math.min(64, y - min + 1);
         Holder<Biome> here = this.biomeAt(this.at.set(x, y, z));
         boolean dry = water == Integer.MIN_VALUE;
         int cover = dry ? this.cover(x, y, z, here) : KEEP;
         boolean covered = false;

         int depth = Math.min(solid, sides ? this.slopeDepth(x, y, z) : DEPTH);
         BlockState[] under = new BlockState[depth];

         for (int d = 0; d < depth; d++) {
            int yy = y - d;
            this.context.updateY(d + 1, solid - d, water, x, yy, z);
            BlockState s = this.rule.tryApply(x, yy, z);
            if (s == null) {
               s = STONE;
            }

            if (d == 0) {
               if (cover == KEEP && dry && SnowCaps.isSnow(s) && this.bareOfSnow(x, y, z, here)) {
                  cover = ROCK;
               }

               covered = dry && s != STONE && cover != ROCK;
            }

            if (cover == ROCK || cover == SNOW && d >= this.snowDeep || dry && !covered && cover != SNOW) {
               if (cover == ROCK || s == STONE || DeepRock.skin(s) || SnowCaps.isSnow(s)) {
                  this.rock(x, z);
                  s = GroundCover.surfaceRock(this.level.getSeed(), x, yy, z, STONE);
               }
            } else if (cover == SNOW) {
               s = Blocks.SNOW_BLOCK.defaultBlockState();
            } else if (cover == DIRT && d == 0 && s.is(Blocks.GRASS_BLOCK)) {
               s = Blocks.COARSE_DIRT.defaultBlockState();
            } else if (s == STONE && (covered || d >= 3)) {
               Strata.Column rock = this.rock(x, z);
               int r = rock == null ? 0 : DeepRock.rock(rock, yy, 0.0F, 0.0F);
               if (r != 0) {
                  s = GroundCover.rockBlock(r);
               }
            }

            under[d] = s;
         }

         return under;
      }

      /**
       * What happens to the ground after the surface rules, from the same numbers: FreeTerraForged's erosion bares steep and
       * high ground (ScreeFeature, with the preset's thresholds), Lifeforged's mountain snow covers what lies above the snow
       * line. Its full snow model needs the land for 32 blocks around, too much for one far column; the line alone does here.
       */
      private int cover(int x, int y, int z, Holder<Biome> biome) {
         GeneratorContext ctx = this.gen.generatorContext().orElse(null);
         if (ctx == null || this.level.dimension() != net.minecraft.world.level.Level.OVERWORLD || MountainSnow.seaBiome(biome) || MountainSnow.glacier(biome)) {
            return KEEP;
         }

         Cell cell = this.cell;
         cell.copyFrom(etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.getCachedOrLookup(ctx.lookup, x, z, false));
         if (cell.gradient == 0.0F) {
            this.steepness(ctx, cell, x, z);
         }

         float steep = cell.gradient;
         boolean own = MountainSnow.keepsOwnSurface(biome);
         if (this.scree != null && ctx.screeNoises != null && !cell.terrain.isWetland() && !biome.is(Biomes.DESERT) && !biome.is(Biomes.BADLANDS)
            && !biome.is(Biomes.WOODED_BADLANDS)) {
            Levels levels = ctx.heightmap.levels();
            float height = cell.height + ctx.screeNoises.rand.compute(x, z, 0) * this.scree.heightModifier();
            steep = cell.gradient + ctx.screeNoises.rand.compute(x, z, 1) * this.scree.slopeModifier();
            float base = levels.water
               + ContinentalHydrology.getComplexWaterHeight(cell.waterTable, cell.upliftVerticalScale, cell.continentSizeModifier, levels);
            float rockLine = ColumnDecorator.sampleNoise(x, z, this.scree.rockVar() / 255.0F, base + this.scree.rockMin() / 255.0F);
            float dirtLine = ColumnDecorator.sampleNoise(x, z, this.scree.dirtVar() / 255.0F, base + this.scree.dirtMin() / 255.0F);
            if (steep > this.scree.rockSteepness()) {
               return ROCK;
            }

            if (!own && this.snowy(x, y, z, biome)) {
               return SNOW;
            }

            if (!own && height > rockLine) {
               return ROCK;
            }

            return steep > this.scree.dirtSteepness() && height > dirtLine ? DIRT : KEEP;
         }

         return !own && this.snowy(x, y, z, biome) ? SNOW : KEEP;
      }

      /** How deep the column shows from the side: down to the lowest ground four blocks around. */
      private int slopeDepth(int x, int y, int z) {
         int low = y;
         for (int i = 0; i < 4; i++) {
            int nx = i == 0 ? x + 4 : i == 1 ? x - 4 : x;
            int nz = i == 2 ? z + 4 : i == 3 ? z - 4 : z;
            low = Math.min(low, this.gen.getBaseHeight(nx, nz, Heightmap.Types.OCEAN_FLOOR_WG, this.level, this.random));
         }

         return Math.min(DEEPEST, Math.max(DEPTH, y - low + 2));
      }

      /** WorldLookup.computeSteepness for a slope that is even over three blocks: two heights around instead of eight. */
      private void steepness(GeneratorContext ctx, Cell cell, int x, int z) {
         float a = this.heightAt(ctx, x + 1, z) - cell.height;
         float b = this.heightAt(ctx, x, z + 1) - cell.height;
         float total = 2.0F * (Math.abs(a) + Math.abs(b) + Math.abs(a + b) + Math.abs(a - b));
         cell.gradient = total * (10.0F * 15.0F / 8.0F);
      }

      private float heightAt(GeneratorContext ctx, int x, int z) {
         return Math.max(ctx.heightmap.levels().water, etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.getCachedOrLookup(ctx.lookup, x, z, false).height);
      }

      private int snowGround(int x, int z) {
         Kept k = TILE.get().kept;
         if (k == null || !MountainSnow.active(WorldLock.activeSettings())) {
            return SNOW_UNKNOWN;
         }

         long key = ChunkPos.asLong(x >> 4, z >> 4);
         int slot = (int)it.unimi.dsi.fastutil.HashCommon.mix(key) & k.snows.length() - 1;
         Snow s = k.snows.get(slot);
         if (s == null || s.key != key) {
            s = new Snow(key, this.snow(x >> 4, z >> 4));
            k.snows.set(slot, s);
         }

         return s.ground == null ? 0 : s.ground[(z & 15) * 16 + (x & 15)];
      }

      private byte[] snow(int cx, int cz) {
         GeneratorContext ctx = this.gen.generatorContext().orElse(null);
         int mx = (cx << 4) + 8;
         int mz = (cz << 4) + 8;
         int my = this.gen.getBaseHeight(mx, mz, Heightmap.Types.OCEAN_FLOOR_WG, this.level, this.random);
         if (ctx == null || StillLifeClimateBridge.snowLineDistance(mx, my, mz) < -220.0 && StillLifeClimateBridge.seaLevelTemperature(mx, mz) > SnowModel.POLAR_T + 0.4) {
            // far below the snow line and far from the pole: none
            return null;
         }

         long seed = this.level.getSeed();
         SnowField.Chunk field = SnowField.get(ctx, seed, cx, cz);
         if (field == null) {
            return null;
         }

         int x0 = cx << 4;
         int z0 = cz << 4;
         int[] heights = new int[SnowModel.GSIZE * SnowModel.GSIZE];
         for (int dz = 0; dz < SnowModel.GSIZE; dz++) {
            for (int dx = 0; dx < SnowModel.GSIZE; dx++) {
               heights[dz * SnowModel.GSIZE + dx] = this.gen.getBaseHeight(x0 + dx - SnowModel.GR, z0 + dz - SnowModel.GR, Heightmap.Types.OCEAN_FLOOR_WG, this.level, this.random);
            }
         }

         boolean feather = NaturalSnow.active(WorldLock.activeSettings());
         byte[] out = new byte[256];
         for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
               int i = lz * 16 + lx;
               int gx = lx + SnowModel.GR;
               int gz = lz + SnowModel.GR;
               int y = heights[gz * SnowModel.GSIZE + gx];
               Holder<Biome> biome = this.biomeAt(this.at.set(x0 + lx, y, z0 + lz));
               int face = SnowModel.face(heights, gx, gz);
               if (MountainSnow.keepsOwnSurface(biome) && !MountainSnow.steepRock(face)) {
                  out[i] = SNOW_UNKNOWN;
                  continue;
               }

               double score = field.score(i, y);
               if (!feather) {
                  out[i] = (byte)(score >= 0.0 ? 2 : 0);
                  continue;
               }

               float depth = field.depth(i, y);
               int step = SnowModel.step(seed, x0 + lx, z0 + lz, heights, gx, gz, face, score, depth);
               if (step == SnowModel.STEP_WHITE) {
                  out[i] = (byte)(2 + Math.max(0, Math.min(SnowModel.RISER_CAP, SnowModel.drop(heights, gx, gz) - 1)));
               } else if (step == SnowModel.STEP_NONE && score >= 0.0 && SnowModel.snowGround(depth, face, SnowModel.ledge(seed, x0 + lx, z0 + lz))) {
                  out[i] = 2;
               }
            }
         }

         return out;
      }

      private boolean snowy(int x, int y, int z, Holder<Biome> biome) {
         int model = MountainSnow.waterBiome(biome) ? 0 : this.snowGround(x, z);
         this.snowDeep = Math.max(1, model);
         if (model != SNOW_UNKNOWN) {
            return model > 0;
         }

         if (TILE.get().kept != null) {
            return false;
         }

         // the line lies far above warm lowland; asking for it costs more than everything else here
         return MountainSnow.active(WorldLock.activeSettings()) && !MountainSnow.waterBiome(biome)
            && (y > this.snowPossible || biome.value().coldEnoughToSnow(this.at.set(x, y, z))) && (this.step > 0 ? overLine(x, y, z) : StillLifeClimateBridge.snowLineDistance(x, y, z)) > SNOW_FROM;
      }

      /** Snow ground from the biome's own rules that mountain_snow takes away again: well below the line. */
      private boolean bareOfSnow(int x, int y, int z, Holder<Biome> biome) {
         if (TILE.get().kept != null) {
            return !MountainSnow.glacier(biome) && !MountainSnow.waterBiome(biome) && this.snowGround(x, z) == 0;
         }

         return MountainSnow.active(WorldLock.activeSettings()) && !MountainSnow.glacier(biome) && !MountainSnow.keepsOwnSurface(biome)
            && !MountainSnow.waterBiome(biome) && StillLifeClimateBridge.snowLineDistance(x, y, z) < -SNOW_FROM - 60.0;
      }

      private Strata.Column rock(int x, int z) {
         if (!GroundCover.deep() || this.level.dimension() != net.minecraft.world.level.Level.OVERWORLD) {
            return null;
         }

         DeepRock.world(this.level.getSeaLevel(), this.level.getMaxBuildHeight());
         if (DeepRock.ctx == null) {
            DeepRock.ctx = this.gen.generatorContext().orElse(null);
         }

         return DeepRock.ctx == null ? null : GroundCover.column(this.level.getSeed(), x, z);
      }

      /** Stands in for the chunk around the column: rules ask it for its position and for heights (steep slopes). */
      private final class Around extends ProtoChunk {
         private ChunkPos pos = ChunkPos.ZERO;

         Around(Registry<Biome> biomes) {
            super(ChunkPos.ZERO, UpgradeData.EMPTY, Column.this.level, biomes, null);
         }

         void at(int x, int z) {
            if (this.pos.x != x >> 4 || this.pos.z != z >> 4) {
               this.pos = new ChunkPos(x >> 4, z >> 4);
            }
         }

         @Override
         public ChunkPos getPos() {
            return this.pos;
         }

         @Override
         public int getHeight(Heightmap.Types type, int x, int z) {
            return Column.this.gen.getBaseHeight(this.pos.getMinBlockX() + (x & 15), this.pos.getMinBlockZ() + (z & 15), type,
               Column.this.level, Column.this.random) - (type.isOpaque().test(Blocks.WATER.defaultBlockState()) ? 1 : 0);
         }

         // FreeTerraForged adds this method to chunks; this one has no fixed place, so it must not keep a cell cache
         public etcodehome.freeterraforged.world.worldgen.cell.Cell[] freeterraforged$getOrCreateChunkCells(
            etcodehome.freeterraforged.world.worldgen.GeneratorContext context) {
            return null;
         }
      }
   }
}
