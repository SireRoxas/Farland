package farland;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import it.unimi.dsi.fastutil.HashCommon;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.QuartPos;
import net.minecraft.core.Direction.Axis;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.LeavesBlock;
import etcodehome.freeterraforged.world.worldgen.GeneratorContext;
import etcodehome.freeterraforged.world.worldgen.densityfunction.CellSampler.LookupScope;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.jetbrains.annotations.Nullable;
import stilllife.ftfbridge.FarGround;
import stilllife.ftfbridge.FarCaves.Cut;
import stilllife.ftfbridge.FarGround.Ground;

public final class LandTiles implements AutoCloseable {
   public static final int LEVELS = 5;
   public static final int DEFAULT_BIOME_BLEND = 0;
   public static final int MAX_BIOME_BLEND = 32;
   public static final int EXACT = Integer.getInteger("farland.exact", 1);
   private static final int S = 32;
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   private static final BlockState WATER = Blocks.WATER.defaultBlockState();
   private static final int LOOKS = 12;
   private static final Map<Land, Map<Holder<Biome>, LandTiles.Look[]>> SEEN = Collections.synchronizedMap(new WeakHashMap<>());
   private final Land land;
   private final Map<Holder<Biome>, LandTiles.Look[]> looks;
   private final LodTile[] spare = new LodTile[4];
   private final BlockState[] slabs = new BlockState[256];
   private final BlockState[] over = new BlockState[256];
   private boolean trees = true;
   private boolean missing;
   private boolean blank;
   private final java.util.Set<Holder<Biome>> lacking = new java.util.HashSet<>();
   /** Looks from before the mods changed: they stand in until there is a new one. */
   private static final java.util.Set<LandTiles.Look> OLD = java.util.Collections.newSetFromMap(java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>()));
   private int blend;
   private final Worn worn = new Worn();
   private Worn wear;
   private Sketch sketch;
   /** While the land is only sketched. */
   private Sketch rough;
   private final float[] steep = new float[1024];
   private final float[] gentle = new float[1024];
   private final Map<Block, Optional<BlockState>> loose = new IdentityHashMap<>();
   private static final int LOOKS_VERSION = 15;
   private static final int SAVED = 6;
   private boolean real;
   private final Int2IntOpenHashMap lit = new Int2IntOpenHashMap();
   private static final int SHEET = 3;
   private final Map<Holder<Biome>, Optional<BlockState>> trunks = new IdentityHashMap<>();

   /** By its sound, for mods put grass and mud into the tag of sand so that cacti may stand there. */
   private static boolean sandy(BlockState s) {
      return s.getSoundType() == net.minecraft.world.level.block.SoundType.SAND;
   }

   /** Gravel or cobble, whatever slab or kind of it this is. */
   private static Optional<BlockState> loose(Block b) {
      String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(b).getPath();
      return !name.contains("gravel") && !name.contains("cobble")
         ? Optional.empty()
         : Optional.of((name.contains("gravel") ? Blocks.GRAVEL : (name.contains("mossy") ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE)).defaultBlockState());
   }

   private static boolean stony(BlockState s) {
      return s.is(BlockTags.SNOW) || s.getSoundType() == net.minecraft.world.level.block.SoundType.STONE || s.getSoundType() == net.minecraft.world.level.block.SoundType.DEEPSLATE;
   }

   /** Rock for the trees, by what is there before scree falls on it: gravel on a cliff is no soil. Learned and asked for in the same way. */
   private static boolean bare(Ground g) {
      return g.drawn().length == 0 || stony(g.drawn()[0]);
   }

   private static boolean rock(Ground g) {
      BlockState s = g.drawn().length == 0 ? STONE : g.drawn()[0];
      return !s.is(BlockTags.DIRT) && !s.is(BlockTags.SAND) && !s.is(BlockTags.SNOW);
   }

   public LandTiles(Land land) {
      this.land = land;
      this.looks = looks(land);
   }

   private static Map<Holder<Biome>, LandTiles.Look[]> looks(Land land) {
      synchronized (SEEN) {
         Map<Holder<Biome>, LandTiles.Look[]> m = SEEN.get(land);
         if (m == null) {
            SEEN.put(land, m = new ConcurrentHashMap<>());
            land.stands.begin(land.biomes);
            load(land, m);
         }

         return m;
      }
   }

   public static String describe(Land land, String path) {
      StringBuilder b = new StringBuilder();
      looks(land).forEach((k, some) -> {
         if (((ResourceKey)k.unwrapKey().get()).location().getPath().equals(path)) {
            for (LandTiles.Look look : some) {
               if (look != null) {
                  int n = 0;

                  for (int c = 0; c < 256; c++) {
                     for (BlockState s : look.states[c]) {
                        if (Woods.big(s)) {
                           n++;
                           break;
                        }
                     }
                  }

                  b.append(String.format(Locale.ROOT, " [%d,%d s%.2f r%.2f t%.2f]", look.cx, look.cz, look.slope, look.rock, (float)n / 256.0F));
               }
            }
         }
      });
      return b.toString();
   }

   private static Path file() {
      return Loader.config().resolve("farland-looks.bin");
   }

   private static String mods(Land land) {
      StringBuilder b = new StringBuilder();
      Loader.mods().stream().sorted().forEach(b::append);
      land.level.getServer().getPackRepository().getSelectedIds().stream().sorted().forEach(b::append);
      return Integer.toHexString(b.toString().hashCode()) + "-" + b.length() + "-" + land.packs();
   }

   private static void load(Land land, Map<Holder<Biome>, LandTiles.Look[]> into) {
      Path file = file();
      if (Files.exists(file)) {
         try {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(Files.newInputStream(file)), 65536))) {
               if (in.readInt() == LOOKS_VERSION) {
                  boolean same = in.readUTF().equals(mods(land));
                  BlockState[] states = new BlockState[in.readInt()];
                  HolderLookup<Block> blocks = land.level.holderLookup(Registries.BLOCK);

                  for (int i = 0; i < states.length; i++) {
                     states[i] = BlockStateParser.parseForBlock(blocks, in.readUTF(), false).blockState();
                  }

                  int n = in.readInt();

                  for (int i = 0; i < n; i++) {
                     ResourceLocation id = ResourceLocation.parse(in.readUTF());
                     LandTiles.Look[] some = new LandTiles.Look[LOOKS];
                     int k = in.readInt();

                     for (int j = 0; j < k; j++) {
                        short[][][] at = new short[2][256][];
                        BlockState[][][] of = new BlockState[2][256][];
                        short[] deep = new short[256];
                        BlockState[] skin = new BlockState[256];

                        for (int c = 0; c < 256; c++) {
                           deep[c] = in.readShort();
                           skin[c] = states[in.readInt()];

                           for (int u = 0; u < 2; u++) {
                              int m = in.readUnsignedShort();
                              at[u][c] = new short[m];
                              of[u][c] = new BlockState[m];

                              for (int q = 0; q < m; q++) {
                                 at[u][c][q] = in.readShort();
                                 of[u][c][q] = states[in.readInt()];
                              }
                           }
                        }

                        byte[] steep = new byte[256];
                        in.readFully(steep);
                        some[j] = look(at[0], of[0], at[1], of[1], deep, skin, steep, in.readFloat(), in.readFloat(), in.readInt(), in.readInt());
                     }

                     if (!same) {
                        // (one of each is enough to stand in)
                        java.util.Arrays.fill(some, 1, LOOKS, null);
                        if (some[0] != null) {
                           OLD.add(some[0]);
                        }
                     }

                     land.biomes.getHolder(id).ifPresent(b -> into.put(b, some));
                  }

                  if (same) {
                     land.drifts.load(in);
                     land.stands.load(in, land.biomes);
                  }

                  Farland.LOG.info("[farland] {} biomes' looks known from before{}", into.size(), same ? "" : ", with other mods: they are looked at anew");
                  return;
               }
            }
         } catch (CommandSyntaxException | RuntimeException | IOException var21) {
            into.clear();
            Farland.LOG.info("[farland] Biomes' looks are learned anew ({})", var21.toString());
         }
      }
   }

   static void save(Land land) {
      Map<Holder<Biome>, LandTiles.Look[]> looks = SEEN.get(land);
      if (looks != null && !looks.isEmpty()) {
         Path file = file();
         Path temp = file.resolveSibling("farland-looks.tmp");

         try {
            Map<Holder<Biome>, List<LandTiles.Look>> all = new HashMap<>();
            Map<BlockState, Integer> numbers = new IdentityHashMap<>();
            List<BlockState> states = new ArrayList<>();
            looks.forEach((b, some) -> {
               List<LandTiles.Look> list = new ArrayList<>();

               for (int i = 0; i < LOOKS && some[i] != null; i++) {
                  list.add(some[i]);

                  for (BlockState[][] ofx : List.of(some[i].states, some[i].sunken, new BlockState[][]{some[i].skin})) {
                     for (BlockState[] column : ofx) {
                        for (BlockState s : column) {
                           numbers.computeIfAbsent(s, k -> {
                              states.add(k);
                              return states.size() - 1;
                           });
                        }
                     }
                  }
               }

               if (!list.isEmpty() && b.unwrapKey().isPresent()) {
                  all.put((Holder<Biome>)b, list);
               }
            });

            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(new GZIPOutputStream(Files.newOutputStream(temp)), 65536))) {
               out.writeInt(LOOKS_VERSION);
               out.writeUTF(mods(land));
               out.writeInt(states.size());

               for (BlockState s : states) {
                  out.writeUTF(BlockStateParser.serialize(s));
               }

               out.writeInt(all.size());

               for (Entry<Holder<Biome>, List<LandTiles.Look>> e : all.entrySet()) {
                  out.writeUTF(((ResourceKey)e.getKey().unwrapKey().get()).location().toString());
                  out.writeInt(e.getValue().size());

                  for (LandTiles.Look look : e.getValue()) {
                     for (int c = 0; c < 256; c++) {
                        out.writeShort(look.deep[c]);
                        out.writeInt(numbers.get(look.skin[c]));

                        for (int u = 0; u < 2; u++) {
                           short[] at = u == 0 ? look.over[c] : look.under[c];
                           BlockState[] of = u == 0 ? look.states[c] : look.sunken[c];
                           out.writeShort(at.length);

                           for (int q = 0; q < at.length; q++) {
                              out.writeShort(at[q]);
                              out.writeInt(numbers.get(of[q]));
                           }
                        }
                     }

                     out.write(look.steep);
                     out.writeFloat(look.slope);
                     out.writeFloat(look.rock);
                     out.writeInt(look.cx);
                     out.writeInt(look.cz);
                  }
               }

               land.drifts.save(out);
               land.stands.save(out);
            }

            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
         } catch (RuntimeException | IOException var19) {
            Farland.LOG.info("[farland] Biomes' looks could not be kept ({})", var19.toString());
         }
      }
   }

   public LandTiles withTrees(boolean on) {
      this.trees = on;
      return this;
   }

   public LandTiles withBiomeBlend(int blocks) {
      this.blend = Math.max(0, Math.min(MAX_BIOME_BLEND, blocks));
      return this;
   }

   public void releaseScratch() {
      Arrays.fill(this.spare, null);
   }

   @Override
   public void close() {
      FarGround.end();
   }

   /** The biomes of which nothing was known. */
   public java.util.List<Holder<Biome>> lacking() {
      return java.util.List.copyOf(this.lacking);
   }

   /** How much is known of a biome, from 0 to 3. */
   public static int looked(Land land, Holder<Biome> biome) {
      LandTiles.Look[] some = looks(land).get(biome);
      int n = 0;

      while (some != null && n < 3 && some[n] != null && !OLD.contains(some[n])) {
         n++;
      }

      return n;
   }

   /** Whether there is a biome of which nothing at all is known yet. */
   public boolean blank() {
      return this.blank;
   }

   public boolean unfinished() {
      return this.missing;
   }

   public LodTile[] generateGroup(int lvl, int groupX, int groupZ) {
      return this.generateGroup(lvl, groupX, groupZ, false);
   }

   public LodTile[] generateGroup(int lvl, int groupX, int groupZ, boolean quick) {
      return this.generate(lvl, groupX, groupZ, lvl <= EXACT && !quick);
   }

   public LodTile[] generateExact(int lvl, int groupX, int groupZ) {
      return this.generate(lvl, groupX, groupZ, true);
   }

   public LodTile[] generateTrees(int lvl, int groupX, int groupZ) {
      this.real = true;

      LodTile[] var4;
      try {
         var4 = this.generate(lvl, groupX, groupZ, false);
      } finally {
         this.real = false;
      }

      return var4;
   }

   /** Four tiles of the coarsest level as they are about, in little time. */
   public LodTile[] sketch(int groupX, int groupZ) {
      LodTile[] out = new LodTile[4];
      this.missing = false;
      this.blank = false;
      this.lacking.clear();

      try {
         GeneratorContext ctx = this.land.open(false) ? this.land.generator.generatorContext().orElse(null) : null;
         if (ctx == null) {
            throw new IllegalStateException("not a FreeTerraForged world");
         }

         if (this.sketch == null) {
            this.sketch = new Sketch();
         }

         int span = 64 << 4;
         this.land.go();
         FarGround.sheet(groupX * span, groupZ * span, 16, 1);

         try (LookupScope cells = this.sketch.open(this.land, ctx, groupX * span, groupZ * span)) {
            this.rough = this.sketch;
            this.wear = null;

            for (int i = 0; i < 4; i++) {
               this.land.go();
               LodTile t = new LodTile(4, (groupX * 2 + (i & 1)) * 32, (groupZ * 2 + (i >> 1)) * 32, 32, this.land.minY >> 4, this.land.height >> 4, this.spare[i], true);
               this.coarse(t);
               this.light(t);
               this.spare[i] = out[i] = t;
            }
         }
      } finally {
         this.rough = null;
         FarGround.end();
      }

      this.missing = false;
      this.blank = false;
      this.lacking.clear();
      return out;
   }

   private LodTile[] generate(int lvl, int groupX, int groupZ, boolean exact) {
      LodTile[] out = new LodTile[4];
      this.missing = false;
      this.blank = false;
      this.lacking.clear();

      try {
         if (!this.land.open(exact)) {
            throw new IllegalStateException("not a FreeTerraForged world");
         }

         for (int i = 0; i < 4; i++) {
            this.land.go();
            LodTile t = new LodTile(
               lvl, (groupX * 2 + (i & 1)) * 32, (groupZ * 2 + (i >> 1)) * 32, 32, this.land.minY >> lvl, this.land.height >> lvl, this.spare[i], true
            );
            if (exact) {
               this.exact(t);
            } else {
               FarGround.sheet(t.voxelX << lvl, t.voxelZ << lvl, 1 << lvl, 32);
               GeneratorContext ctx = lvl <= Worn.COARSEST ? this.land.generator.generatorContext().orElse(null) : null;

               this.wear = ctx == null ? null : this.worn;

               try (LookupScope worn = ctx == null ? null : this.worn.over(ctx, t.voxelX << lvl, t.voxelZ << lvl, 1 << lvl)) {
                  this.coarse(t);
               }
            }

            this.tint(t);
            this.light(t);
            if (exact) {
               ObjectIterator var8 = this.lit.int2IntEntrySet().iterator();

               while (var8.hasNext()) {
                  it.unimi.dsi.fastutil.ints.Int2IntMap.Entry e = (it.unimi.dsi.fastutil.ints.Int2IntMap.Entry)var8.next();
                  t.light[e.getIntKey()] = (byte)e.getIntValue();
               }
            }

            this.spare[i] = out[i] = t;
         }
      } finally {
         FarGround.end();
      }

      return out;
   }

   private static void set(LodTile t, int col, int vy, @Nullable BlockState s) {
      if (vy >= 0 && vy < t.voxelsY) {
         t.states[vy + col * t.voxelsY] = s;
         if (s != null && vy > t.colTop[col]) {
            t.colTop[col] = vy;
         }
      }
   }

   /** What lies on the ground and goes with it, unlike a trunk or a wall. */
   private static boolean lies(BlockState s) {
      return s.getFluidState().isEmpty() && (Woods.rank(s) <= 2 || s.is(Blocks.SNOW) || s.hasProperty(SlabBlock.TYPE));
   }

   /** Of so many blocks of a voxel is the land there, before caves. */
   private static int whole(LodTile t, int at) {
      int step = 1 << t.lvl;
      int col = at / t.voxelsY;
      int x = t.voxelX + (col & 31) << t.lvl;
      int z = t.voxelZ + (col >> 5) << t.lvl;
      int y = at % t.voxelsY + t.voxelMinY << t.lvl;
      int n = 0;

      for (int i = 0; i < step * step; i++) {
         n += Math.max(0, Math.min(step, FarGround.at(x + i % step, z + i / step).y() + 1 - y));
      }

      return n;
   }

   /**
    * For the noise, what is laid on the land is air. The lava rock around a crater is there whatever is below, and scree and drifts
    * only where the land they lie on is.
    */
   private Cut unbuilt(int cx, int cz, Cut cut) {
      boolean crater = this.land.crater(cx, cz);
      int[] base = new int[256];
      boolean[] open = new boolean[256];
      Arrays.fill(base, Integer.MIN_VALUE);

      for (int a : cut.at()) {
         int c = a & 255;
         if (base[c] == Integer.MIN_VALUE) {
            base[c] = this.land.generator.getBaseHeight((cx << 4) + (c & 15), (cz << 4) + (c >> 4), Heightmap.Types.OCEAN_FLOOR_WG, this.land.level, this.land.random) - 1;
         }

         open[c] |= !crater && a >> 8 == base[c];
      }

      int[] at = new int[cut.at().length];
      byte[] dark = new byte[at.length];
      boolean[] wet = new boolean[at.length];
      int n = 0;

      for (int i = 0; i < at.length; i++) {
         int c = cut.at()[i] & 255;
         if (open[c] || cut.at()[i] >> 8 <= base[c]) {
            at[n] = cut.at()[i];
            dark[n] = cut.dark()[i];
            wet[n++] = cut.wet()[i];
         }
      }

      return n == at.length ? cut : new Cut(cut.key(), Arrays.copyOf(at, n), Arrays.copyOf(dark, n), Arrays.copyOf(wet, n));
   }

   private void hollow(LodTile t, int cx, int cz, Cut cut) {
      cut = this.unbuilt(cx, cz, cut);
      Int2IntOpenHashMap n = new Int2IntOpenHashMap();

      for (int i = 0; i < cut.at().length; i++) {
         int x = (cx << 4) + (cut.at()[i] & 15);
         int z = (cz << 4) + (cut.at()[i] >> 4 & 15);
         int at = t.blockIndex(x, cut.at()[i] >> 8, z);
         if (at >= 0) {
            n.addTo(at, 1);
         }
      }

      for (int i = 0; i < cut.at().length; i++) {
         int x = (cx << 4) + (cut.at()[i] & 15);
         int z = (cz << 4) + (cut.at()[i] >> 4 & 15);
         int at = t.blockIndex(x, cut.at()[i] >> 8, z);
         // on a slope a voxel is not all land: what counts is how much of its land the cave leaves
         if (at >= 0 && n.get(at) > 0 && (t.lvl == 0 || n.get(at) * 2 > whole(t, at))) {
            n.put(at, 0);
            int vy = at % t.voxelsY;
            int col = at / t.voxelsY;
            t.states[at] = cut.wet()[i] ? WATER : null;
            t.invalidateRock(col, vy);
            this.lit.put(at, Math.max(0, 15 - cut.dark()[i]));

            for (int up = vy + 1; up <= t.colTop[col] && !this.lit.containsKey(up + col * t.voxelsY); up++) {
               BlockState s = t.states[up + col * t.voxelsY];
               if (s == null || !lies(s)) {
                  break;
               }

               t.states[up + col * t.voxelsY] = null;
            }

            while (t.colTop[col] >= 0 && t.states[t.colTop[col] + col * t.voxelsY] == null) {
               t.colTop[col]--;
            }
         }
      }

      ObjectIterator var18 = this.lit.int2IntEntrySet().iterator();

      while (var18.hasNext()) {
         it.unimi.dsi.fastutil.ints.Int2IntMap.Entry e = (it.unimi.dsi.fastutil.ints.Int2IntMap.Entry)var18.next();
         int at = e.getIntKey();
         int col = at / t.voxelsY;
         int vy = at % t.voxelsY;

         for (int ix = 0; ix < 6; ix++) {
            int x = (col & 31) + (ix == 0 ? 1 : (ix == 1 ? -1 : 0));
            int z = (col >> 5) + (ix == 2 ? 1 : (ix == 3 ? -1 : 0));
            int y = vy + (ix == 4 ? 1 : (ix == 5 ? -1 : 0));
            if (x >= 0 && z >= 0 && x < 32 && z < 32 && y >= 0 && y < t.voxelsY) {
               int c = x + z * 32;
               int wall = y + c * t.voxelsY;
               if (t.states[wall] == STONE && !this.lit.containsKey(wall)) {
                  BlockState rock = this.rockAt(t.voxelX + x << t.lvl, y + t.voxelMinY << t.lvl, t.voxelZ + z << t.lvl);
                  if (rock != STONE) {
                     t.states[wall] = rock;
                     t.invalidateRock(c, y);
                  }
               }
            }
         }
      }
   }

   private void exact(LodTile t) {
      int chunks = 2 << t.lvl;
      int step = 1 << t.lvl;
      int x0 = t.voxelX << t.lvl;
      int z0 = t.voxelZ << t.lvl;
      byte[] rank = t.light;
      Arrays.fill(rank, (byte)0);
      Ground[] ground = new Ground[256];

      for (int cz = z0 >> 4; cz < (z0 >> 4) + chunks; cz++) {
         for (int cx = x0 >> 4; cx < (x0 >> 4) + chunks; cx++) {
            this.land.go();
            Woods.Things things = this.trees ? this.land.woods.done(cx, cz) : null;

            for (int i = 0; i < 256; i++) {
               int x = (cx << 4) + (i & 15);
               int z = (cz << 4) + (i >> 4);
               Ground g = ground[i] = FarGround.at(x, z);
               if ((x & step - 1) == 0 && (z & step - 1) == 0) {
                  int col = (x >> t.lvl) - t.voxelX + ((z >> t.lvl) - t.voxelZ) * 32;
                  t.biomes[col] = t.tints[col] = this.land.biome(QuartPos.fromBlock(x), QuartPos.fromBlock(g.y()), QuartPos.fromBlock(z));
                  int rock = (g.y() - g.drawn().length >> t.lvl) - t.voxelMinY;
                  int from = col * t.voxelsY;
                  Arrays.fill(t.states, from, from + Math.max(0, Math.min(t.voxelsY, rock + 1)), STONE);
                  t.rockTop[col] = rock;
                  t.colTop[col] = Math.max(t.colTop[col], rock);
               }
            }

            for (int ix = 0; ix < 256; ix++) {
               Ground g = ground[ix];
               int col = ((cx << 4) + (ix & 15) >> t.lvl) - t.voxelX + (((cz << 4) + (ix >> 4) >> t.lvl) - t.voxelZ) * 32;

               for (int d = g.drawn().length - 1; d >= 0; d--) {
                  this.show(t, rank, col, g.y() - d, g.drawn()[d]);
               }

               for (int y = g.y() + 1; y <= g.top(); y++) {
                  this.show(t, rank, col, y, WATER);
               }
            }

            if (things != null) {
               this.things(t, rank, cx, cz, ground, things);
               this.remember(t, cx, cz, ground, things);
               byte[] steep = this.land.steep(cx, cz);
               this.land.drifts.learn(cx, cz, ground, things, steep);
               this.stand(cx, cz, ground, things, steep);
            }
         }
      }

      this.lit.clear();

      for (int cz = z0 >> 4; cz < (z0 >> 4) + chunks; cz++) {
         for (int cx = x0 >> 4; cx < (x0 >> 4) + chunks; cx++) {
            this.land.go();
            Cut cut = t.lvl > 1 ? null : this.land.cut(cx, cz);
            if (cut != null) {
               this.hollow(t, cx, cz, cut);
            }
         }
      }

      for (int top : t.colTop) {
         t.maxSolidY = Math.max(t.maxSolidY, top);
      }
   }

   private static byte merge(BlockState s, int y, int lvl) {
      int shut = s.getBlock() instanceof LeavesBlock ? 15 : Math.min(15, s.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
      return (byte)((shut + 1 << lvl) + (y & (1 << lvl) - 1));
   }

   private void show(LodTile t, byte[] rank, int col, int y, BlockState s) {
      int vy = (y >> t.lvl) - t.voxelMinY;
      if (vy >= 0 && vy < t.voxelsY) {
         int at = vy + col * t.voxelsY;
         if (t.lvl == 0) {
            set(t, col, vy, s.isAir() ? null : s);
         } else {
            byte r = merge(s, y, t.lvl);
            if (!s.isAir() && r >= rank[at]) {
               rank[at] = r;
               set(t, col, vy, s);
               t.invalidateRock(col, vy);
            }
         }
      }
   }

   private static boolean slab(BlockState s) {
      return s.hasProperty(SlabBlock.TYPE) && s.getValue(SlabBlock.TYPE) == SlabType.BOTTOM && s.getFluidState().isEmpty();
   }

   private static BlockState whole(BlockState slab) {
      return slab.setValue(SlabBlock.TYPE, SlabType.DOUBLE);
   }

   private static boolean plant(BlockState s) {
      return !s.isAir() && !s.blocksMotion() && s.getFluidState().isEmpty();
   }

   /**
    * Terrain Slabs lets down what lies on a slab, by the block below it, and Voxy's models know none. So close by the snow takes the
    * slab's place with its height, and a plant stands on the ground. Where a voxel is more than a block, half a block is not to be
    * seen, but which block is on top is: the slab is as the whole block, and snow is the ground's colour.
    */
   private void things(LodTile t, byte[] rank, int cx, int cz, Ground[] ground, Woods.Things things) {
      BlockState[] slabs = this.slabs;
      BlockState[] over = this.over;
      Arrays.fill(slabs, null);
      Arrays.fill(over, null);
      boolean any = false;

      for (int k = 0; k < things.at().length; k++) {
         int c = things.at()[k] & 0xFF;
         if (things.at()[k] >> 8 == ground[c].y() + 1 && slab(things.states()[k])) {
            slabs[c] = things.states()[k];
            any = true;
         }
      }

      for (int k = 0; k < things.at().length; k++) {
         int c = things.at()[k] & 0xFF;
         int up = (things.at()[k] >> 8) - ground[c].y() - (slabs[c] == null ? 0 : 1);
         BlockState s = things.states()[k];
         if (up == 1 && (s.is(Blocks.SNOW) || t.lvl == 0 && slabs[c] != null && plant(s))) {
            over[c] = s;
            any = true;
         }
      }

      for (int k = 0; k < things.at().length; k++) {
         int at = things.at()[k];
         int c = at & 0xFF;
         int col = ((cx << 4) + (at & 15) >> t.lvl) - t.voxelX + (((cz << 4) + (at >> 4 & 15) >> t.lvl) - t.voxelZ) * 32;
         BlockState s = things.states()[k];
         int y = at >> 8;
         if (s == slabs[c] && y == ground[c].y() + 1 && (t.lvl > 0 || over[c] != null) || s == over[c] && y <= ground[c].y() + 2 && (t.lvl > 0 || slabs[c] != null)) {
            continue;
         }

         if (t.lvl > 0 && y <= ground[c].y() && y >= ground[c].y() - 1 && s.is(Blocks.DIRT) && ground[c].drawn().length > 0 && ground[c].drawn()[0].is(BlockTags.DIRT)) {
            // under a trunk or a slab, where nobody sees it
            s = ground[c].drawn()[0];
         }

         if (t.lvl > 0 && y <= ground[c].y() && !s.isAir()) {
            int vy = (y >> t.lvl) - t.voxelMinY;
            if (vy >= 0 && vy < t.voxelsY && rank[vy + col * t.voxelsY] == merge(s, y, t.lvl)) {
               t.states[vy + col * t.voxelsY] = s;
               continue;
            }
         }

         this.show(t, rank, col, y, s);
      }

      for (int c = 0; any && c < 256; c++) {
         if (slabs[c] != null || over[c] != null) {
            int col = ((cx << 4) + (c & 15) >> t.lvl) - t.voxelX + (((cz << 4) + (c >> 4) >> t.lvl) - t.voxelZ) * 32;
            int y = ground[c].y();
            if (t.lvl > 0) {
               this.show(t, rank, col, y, over[c] != null ? Blocks.SNOW_BLOCK.defaultBlockState() : whole(slabs[c]));
            } else if (slabs[c] != null && over[c] != null) {
               boolean snow = over[c].is(Blocks.SNOW);
               this.show(
                  t, rank, col, y + 1, snow ? over[c].setValue(SnowLayerBlock.LAYERS, Math.min(8, over[c].getValue(SnowLayerBlock.LAYERS) + 4)) : over[c]
               );
               if (!snow) {
                  this.show(t, rank, col, y, whole(slabs[c]));
               }
            }
         }
      }
   }

   private BlockState rockAt(int x, int y, int z) {
      return this.rough == null ? FarGround.rockAt(x, y, z) : this.rough.rock(x, y, z);
   }

   private void coarse(LodTile t) {
      int step = 1 << t.lvl;
      int half = step >> 1;
      Ground[] ground = new Ground[1024];

      for (int col = 0; col < 1024; col++) {
         if ((col & 31) == 0) {
            this.land.go();
         }

         int x = (t.voxelX + (col & 31) << t.lvl) + half;
         int z = (t.voxelZ + (col >> 5) << t.lvl) + half;
         if (this.rough != null) {
            ground[col] = this.rough.at(x, z);
            t.biomes[col] = t.tints[col] = this.rough.biome;
            continue;
         }

         Ground g = ground[col] = FarGround.coarse(x, z);
         t.biomes[col] = t.tints[col] = this.land.biome(QuartPos.fromBlock(x), QuartPos.fromBlock(g.y()), QuartPos.fromBlock(z));
      }

      float[] slope = t.slope = new float[1024];

      for (int col = 0; col < 1024; col++) {
         Ground g = ground[col];
         int cx = col & 31;
         int cz = col >> 5;
         int low = g.y();
         low = Math.min(low, ground[Math.max(cx - 1, 0) + cz * 32].y());
         low = Math.min(low, ground[Math.min(cx + 1, 31) + cz * 32].y());
         low = Math.min(low, ground[cx + Math.max(cz - 1, 0) * 32].y());
         low = Math.min(low, ground[cx + Math.min(cz + 1, 31) * 32].y());
         if (cx == 0 || cz == 0 || cx == 31 || cz == 31) {
            low = Math.min(low, g.y() - 2 * step);
         }

         int x = (t.voxelX + cx << t.lvl) + half;
         int z = (t.voxelZ + cz << t.lvl) + half;
         int top = (g.y() >> t.lvl) - t.voxelMinY;
         int rock = Math.min(top - 1, (low >> t.lvl) - t.voxelMinY - 1);
         int from = col * t.voxelsY;
         Arrays.fill(t.states, from, from + Math.max(0, Math.min(t.voxelsY, rock + 1)), STONE);
         t.rockTop[col] = rock;

         for (int vy = Math.max(0, rock + 1); vy < top; vy++) {
            int d = g.y() - (vy + t.voxelMinY << t.lvl) - (step - 1);
            set(
               t, col, vy, d >= g.drawn().length || d < 0 || d >= 4 && g.drawn()[d] == STONE ? this.rockAt(x, vy + t.voxelMinY << t.lvl, z) : g.drawn()[d]
            );
         }

         BlockState cover = g.drawn().length == 0 ? STONE : g.drawn()[0];
         slope[col] = slope(ground, col, step);
         this.steep[col] = this.wear == null ? slope[col] * 0.6F : this.wear.steep(cx, cz);
         this.gentle[col] = this.wear == null ? this.steep[col] : this.wear.gentlest(cx, cz);
         boolean dry = g.top() <= g.y();
         boolean white = this.rough != null ? dry && cover.is(Blocks.SNOW_BLOCK) : dry && this.land.drifts.white(x, g.y(), z, this.steep[col], south(ground, col, step), cover.is(Blocks.SNOW_BLOCK) && slope[col] < 1.4F, step);
         if (dry && white && !cover.is(BlockTags.SNOW) && !cover.is(BlockTags.ICE)) {
            cover = Blocks.SNOW_BLOCK.defaultBlockState();
         } else if (dry && !white && cover.is(Blocks.SNOW_BLOCK)) {
            int d = 1;

            while (d < g.drawn().length && g.drawn()[d].is(Blocks.SNOW_BLOCK)) {
               d++;
            }

            // what the snow leaves bare is rock, unless it is flat
            cover = d < g.drawn().length ? g.drawn()[d] : STONE;
            cover = slope[col] < 0.35F && cover.is(BlockTags.DIRT) ? Blocks.GRASS_BLOCK.defaultBlockState() : this.rockAt(x, g.y(), z);
         }

         set(t, col, top, cover);

         for (int vy = top + 1; vy <= (g.top() >> t.lvl) - t.voxelMinY; vy++) {
            set(t, col, vy, WATER);
         }

         if (g.top() > g.y() && (g.top() >> t.lvl) - t.voxelMinY == top) {
            set(t, col, top, WATER);
         }
      }

      if (this.trees) {
         for (int col = 0; col < 1024; col++) {
            this.look(t, ground[col], col, slope[col]);
         }

         if (this.real) {
            this.crowns(t, ground);
         }

         // a crown that stands by itself goes down to the ground, or it would float
         this.trunks(t, ground);

         this.ice(t, ground);
      }

      for (int top : t.colTop) {
         t.maxSolidY = Math.max(t.maxSolidY, top);
      }
   }

   private static boolean frozen(BlockState s, boolean own) {
      return s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE) || own && s.is(BlockTags.ICE);
   }

   private void ice(LodTile t, Ground[] ground) {
      int step = 1 << t.lvl;
      int x0 = t.voxelX << t.lvl;
      int z0 = t.voxelZ << t.lvl;
      int sea = this.land.level.getSeaLevel() - 1;
      int base = (sea >> t.lvl) - t.voxelMinY;
      Holder<Biome> berg = null;
      Holder<Biome>[] above = new Holder[1024];
      byte[] floes = this.rough == null ? null : new byte[256];

      for (int col = 0; col < 1024; col++) {
         if (ground[col].y() <= sea + 2) {
            int four = col & -100;
            Holder<Biome> b = this.rough == null ? above[four] : t.biomes[col];
            if (b == null) {
               above[four] = b = this.land.biome(x0 + ((four & 31) + 2 << t.lvl) >> 2, sea >> 2, z0 + ((four >> 5) + 2 << t.lvl) >> 2);
            }

            if (this.land.ice.has(b)) {
               if (berg == null && this.land.ice.bergs(b)) {
                  berg = b;
               }

               int x = x0 + ((col & 31) << t.lvl) + step / 2;
               int z = z0 + (col >> 5 << t.lvl) + step / 2;
               if (this.rough != null) {
                  // (one place stands for four)
                  x &= -32;
                  z &= -32;
                  int in = (x >> 5 & 15) + (z >> 5 & 15) * 16;
                  floes[in] = floes[in] == 0 ? (byte)(this.land.ice.sheet(b, x + 16, z + 16) ? 1 : 2) : floes[in];
               }

               if (this.rough != null ? floes[(x >> 5 & 15) + (z >> 5 & 15) * 16] == 1 : this.land.ice.sheet(b, x, z)) {
                  this.freeze(t, col, base, sea + 3, Blocks.PACKED_ICE.defaultBlockState());
               }
            }
         }
      }

      if (berg != null && this.rough == null) {
         int[] n = new int[1024];
         int[] high = new int[1024];
         BlockState[] states = new BlockState[1024];
         int size = 32 << t.lvl;

         for (int cz = (z0 >> 4) - 1; cz <= z0 + size >> 4; cz++) {
            for (int cx = (x0 >> 4) - 1; cx <= x0 + size >> 4; cx++) {
               this.land.go();
               Ice.Bergs bx = this.land.ice.at(cx, cz, berg);

               for (int k = 0; k < bx.at().length; k++) {
                  int x = (cx - 1 << 4) + (bx.at()[k] & 63) - x0;
                  int z = (cz - 1 << 4) + (bx.at()[k] >> 6 & 63) - z0;
                  if (x >= 0 && z >= 0 && x < size && z < size) {
                     int colx = (z >> t.lvl) * 32 + (x >> t.lvl);
                     n[colx]++;
                     high[colx] += bx.at()[k] >> 12;
                     states[colx] = bx.states()[k];
                  }
               }
            }
         }

         for (int colx = 0; colx < 1024; colx++) {
            if (n[colx] * 3 >= step * step && ground[colx].y() <= sea) {
               this.freeze(t, colx, base, high[colx] / n[colx], states[colx]);
            }
         }
      }
   }

   private void freeze(LodTile t, int col, int base, int top, BlockState s) {
      int half = 1 << t.lvl >> 1;

      for (int vy = base; vy == base || (vy + t.voxelMinY << t.lvl) + half <= top + 1; vy++) {
         set(t, col, vy, s);
         t.invalidateRock(col, vy);
      }
   }

   private void trunks(LodTile t, Ground[] ground) {
      for (int col = 0; col < 1024; col++) {
         int base = (Math.max(ground[col].y(), ground[col].top()) >> t.lvl) - t.voxelMinY;
         int vy = base + 1;

         while (vy <= t.colTop[col] && t.states[vy + col * t.voxelsY] == null) {
            vy++;
         }

         if (vy <= t.colTop[col] && vy != base + 1) {
            int x = col & 31;
            int z = col >> 5;
            int beside = 0;
            beside += x != 0 && t.states[vy + (col - 1) * t.voxelsY] == null ? 0 : 1;
            beside += x != 31 && t.states[vy + (col + 1) * t.voxelsY] == null ? 0 : 1;
            beside += z != 0 && t.states[vy + (col - 32) * t.voxelsY] == null ? 0 : 1;
            beside += z != 31 && t.states[vy + (col + 32) * t.voxelsY] == null ? 0 : 1;
            if (beside <= 1 && vy - base << t.lvl <= 40) {
               BlockState crown = t.states[vy + col * t.voxelsY];
               BlockState trunk = t.lvl <= 2 && vy - base >= 3 ? this.trunk(t.biomes[col]) : null;

               for (int y = base + 1; y < vy; y++) {
                  set(t, col, y, trunk != null && y == base + 1 ? trunk : crown);
               }
            }
         }
      }
   }

   @Nullable
   private BlockState trunk(Holder<Biome> biome) {
      return this.trunks.computeIfAbsent(biome, b -> {
         Map<BlockState, Integer> n = new IdentityHashMap<>();
         LandTiles.Look[] some = this.looks.get(b);

         for (int i = 0; some != null && i < LOOKS && some[i] != null; i++) {
            for (BlockState[] column : some[i].states) {
               for (BlockState s : column) {
                  if (s.is(BlockTags.LOGS) && (!s.hasProperty(BlockStateProperties.AXIS) || s.getValue(BlockStateProperties.AXIS) == Axis.Y)) {
                     n.merge(s, 1, Integer::sum);
                  }
               }
            }
         }

         return n.entrySet().stream().max(Entry.comparingByValue()).map(Entry::getKey);
      }).orElse(null);
   }

   private static float south(Ground[] ground, int col, int step) {
      int x = col & 31;
      int z = col >> 5;
      int z0 = Math.max(z - 1, 0);
      int z1 = Math.min(z + 1, 31);
      return (float)(ground[x + z0 * 32].y() - ground[x + z1 * 32].y()) / (float)((z1 - z0) * step);
   }

   private static float slope(Ground[] ground, int col, int step) {
      int x = col & 31;
      int z = col >> 5;
      int x0 = Math.max(x - 1, 0);
      int x1 = Math.min(x + 1, 31);
      int z0 = Math.max(z - 1, 0);
      int z1 = Math.min(z + 1, 31);
      float a = (float)(ground[x1 + z * 32].y() - ground[x0 + z * 32].y()) / (float)((x1 - x0) * step);
      float b = (float)(ground[x + z1 * 32].y() - ground[x + z0 * 32].y()) / (float)((z1 - z0) * step);
      return (float)Math.sqrt((double)(a * a + b * b));
   }

   /** Over how many of its blocks something of a tree hangs. */
   private int[] crownCover(LodTile t, Ground[] ground, BlockState[] bush) {
      int chunks = 2 << t.lvl;
      int x0 = t.voxelX << t.lvl;
      int z0 = t.voxelZ << t.lvl;
      int span = 32 << t.lvl;
      java.util.BitSet seen = new java.util.BitSet(span * span);
      java.util.BitSet low = new java.util.BitSet(span * span);
      int[] n = new int[1024];
      int[] few = new int[1024];

      for (int cz = (z0 >> 4) - 1; cz <= (z0 >> 4) + chunks; cz++) {
         for (int cx = (x0 >> 4) - 1; cx <= (x0 >> 4) + chunks; cx++) {
            this.land.go();
            Woods.Things things = this.land.woods.crowns(cx, cz);

            for (int k = 0; k < things.at().length; k++) {
               int x = (cx - 1 << 4) + (things.at()[k] & 63) - x0;
               int z = (cz - 1 << 4) + (things.at()[k] >> 6 & 63) - z0;
               if (x >= 0 && z >= 0 && x < span && z < span && Woods.big(things.states()[k])) {
                  int col = (x >> t.lvl) + (z >> t.lvl) * 32;
                  int up = (things.at()[k] >> 12) - ground[col].y();
                  if (up >= Stands.TALL) {
                     if (!seen.get(z * span + x)) {
                        seen.set(z * span + x);
                        n[col]++;
                     }
                  } else if (up > 0 && things.states()[k].getBlock() instanceof LeavesBlock && !low.get(z * span + x)) {
                     low.set(z * span + x);
                     few[col]++;
                     bush[col] = things.states()[k];
                  }
               }
            }
         }
      }

      for (int col = 0; col < 1024; col++) {
         if (few[col] * 2 < 1 << 2 * t.lvl) {
            bush[col] = null;
         }
      }

      return n;
   }

   /** Mostly under a crown, or the middle of a small tree. If one leaf were enough, woods would grow together from afar. */
   private static boolean shown(int[] n, int col, int lvl) {
      int all = 1 << 2 * lvl;
      if (n[col] * 100 >= all * 60) {
         return true;
      } else if (n[col] * 100 < all * 20) {
         return false;
      }

      int x = col & 31;
      int z = col >> 5;

      for (int c = 0; c < 9; c++) {
         int bx = x + c % 3 - 1;
         int bz = z + c / 3 - 1;
         if (bx >= 0 && bz >= 0 && bx < 32 && bz < 32) {
            int o = n[bz * 32 + bx];
            if (o > n[col] || o == n[col] && bz * 32 + bx < col) {
               return false;
            }
         }
      }

      return true;
   }

   private void crowns(LodTile t, Ground[] ground) {
      int chunks = 2 << t.lvl;
      int x0 = t.voxelX << t.lvl;
      int z0 = t.voxelZ << t.lvl;
      int span = 32 << t.lvl;
      byte[] rank = new byte[t.states.length];
      BlockState[] bush = new BlockState[1024];
      int[] crown = this.crownCover(t, ground, bush);

      for (int col = 0; col < 1024; col++) {
         int top = (ground[col].y() >> t.lvl) - t.voxelMinY;
         if (bush[col] != null && ground[col].top() <= ground[col].y() && top >= 0 && top < t.voxelsY && !shown(crown, col, t.lvl)) {
            set(t, col, top, bush[col]);
            t.invalidateRock(col, top);
         }
      }

      for (int cz = (z0 >> 4) - 1; cz <= (z0 >> 4) + chunks; cz++) {
         for (int cx = (x0 >> 4) - 1; cx <= (x0 >> 4) + chunks; cx++) {
            this.land.go();
            Woods.Things things = this.land.woods.crowns(cx, cz);

            for (int k = 0; k < things.at().length; k++) {
               BlockState s = things.states()[k];
               int x = (cx - 1 << 4) + (things.at()[k] & 63) - x0;
               int z = (cz - 1 << 4) + (things.at()[k] >> 6 & 63) - z0;
               if (x >= 0
                  && z >= 0
                  && x < span
                  && z < span
                  && Woods.rank(s) > 2
                  && (Woods.rank(s) == 3 || s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO))) {
                  int col = (x >> t.lvl) + (z >> t.lvl) * 32;
                  int y = things.at()[k] >> 12;
                  if (y - ground[col].y() >= Stands.TALL && shown(crown, col, t.lvl) && y >> t.lvl > Math.max(ground[col].y(), ground[col].top()) >> t.lvl) {
                     this.show(t, rank, col, y, s);
                  }
               }
            }
         }
      }
   }

   private void look(LodTile t, Ground g, int col, float slope) {
      boolean wet = g.top() > g.y();
      int floor = Math.max(g.y(), g.top());
      int step = 1 << t.lvl;
      int x0 = t.voxelX + (col & 31) << t.lvl;
      int z0 = t.voxelZ + (col >> 5) << t.lvl;
      LandTiles.Look[] some = this.looks.get(t.biomes[col]);
      if (some != null && some[0] != null) {
         int n = 0;

         while (n < LOOKS && some[n] != null) {
            n++;
         }

         if (this.rough == null && n < LOOKS && (col & 7) == 4 && (col >> 5 & 7) == 4) {
            this.land.learn(t.biomes[col], x0 >> 4, z0 >> 4);
            this.missing = this.missing | (n < 3 && this.land.learning(t.biomes[col]));
         }

         boolean rock = !wet && rock(g);
         int want = (int)Math.min(255.0F, this.steep[col] * 100.0F);
         int cliff = this.land.cliff();
         int top = (g.y() >> t.lvl) - t.voxelMinY;
         if (!wet && top >= 0 && top < t.voxelsY) {
            BlockState now = t.states[top + col * t.voxelsY];
            if (now != null && !now.is(BlockTags.SNOW) && !now.is(BlockTags.ICE) && (now.is(BlockTags.DIRT) || now.is(BlockTags.SAND) || rock)) {
               long h = HashCommon.mix((long)(x0 >> 4) << 32 ^ (long)(z0 >> 4));
               LandTiles.Look look = this.like(some, n, h, slope, rock, want);
               int c = look.like((z0 + (int)(h >>> 28) & 15) << 4 | x0 + (int)(h >>> 24) & 15, want, cliff);
               BlockState skin = look.skin[c];
               BlockState stones = this.loose.computeIfAbsent(skin.getBlock(), LandTiles::loose).orElse(null);
               boolean loose = stones != null;
               skin = loose ? stones : skin;
               if (Math.abs((look.steep[c] & 255) - want) > 25 || skin.is(BlockTags.SNOW) || skin.is(BlockTags.ICE)) {
                  // nothing there is known that is like this
               } else if (sandy(skin) != sandy(now) && !skin.is(Blocks.MUD) && !skin.is(Blocks.PACKED_MUD)) {
                  // where a beach ends goes by the height, which the sample does not tell
               } else if (stony(skin) && !loose) {
                  // an outcrop, but not in a meadow: there it is one block, and here it would be a big one
                  if (!rock && want * 4 >= cliff * 3) {
                     set(t, col, top, this.rockAt(x0 + (step >> 1), g.y(), z0 + (step >> 1)));
                  }
               } else if (loose || !rock && (skin.is(BlockTags.DIRT) || skin.is(Blocks.PACKED_MUD) || skin.is(BlockTags.SAND) || skin.hasProperty(SlabBlock.TYPE))) {
                  set(t, col, top, skin.is(Blocks.DIRT) ? Blocks.GRASS_BLOCK.defaultBlockState() : skin);
               }
            }
         }

         BlockState surface = wet || top < 0 || top >= t.voxelsY ? null : t.states[top + col * t.voxelsY];
         int hard = surface != null && stony(surface) ? 1 : 0;
         int[] rank = new int[t.voxelsY > 64 ? 64 : t.voxelsY];
         int base = (floor >> t.lvl) - t.voxelMinY;
         int tries = Math.min(4, step);
         if (wet || !this.real)
          {
            LandTiles.Look[] of = new LandTiles.Look[tries * tries];
            int[] places = new int[of.length];
            int woody = 0;
            int bushes = 0;
            BlockState bush = null;
            int gentle = (int)Math.min(255.0F, this.gentle[col] * 100.0F);
            float share = wet || this.real ? -1.0F : this.land.stands.share(t.biomes[col], gentle, hard == 1 || bare(g));
            boolean under = share >= 0.0F && Stands.wooded(share, x0 + (step >> 1), z0 + (step >> 1), step);

            for (int i = 0; i < of.length; i++) {
               int x = x0 + i % tries * step / tries;
               int z = z0 + i / tries * step / tries;
               long h = HashCommon.mix((long)(x >> 4) << 32 ^ (long)(z >> 4));
               LandTiles.Look look = of[i] = wet ? some[(int)(h >>> 8 & 65535L) % n] : this.like(some, n, h, slope, rock, want);
               int c = (z + (int)(h >>> 28) & 15) << 4 | x + (int)(h >>> 24) & 15;
               if (under) {
                  int there = look.wooded(c, gentle);

                  for (int k = 0; k < n && there < 0; k++) {
                     look = of[i] = some[k];
                     there = look.wooded(c, gentle);
                  }

                  c = there < 0 ? c : there;
               } else if (!wet) {
                  c = look.like(c, want, cliff, hard);
                  if (want - (look.steep[c] & 255) > 25) {
                     // steeper than all that is known of this biome: what would hold on there?
                     of[i] = null;
                     continue;
                  }
               }

               places[i] = c;

               woody += look.tall[c] ? 1 : 0;
               if (look.bush[c] != null) {
                  bushes++;
                  bush = look.bush[c];
               }
            }

            // a voxel is all leaves or none. If one of its samples were enough, a wood would cover more the farther it is
            boolean wood = share >= 0.0F ? under : woody > of.length * (0.04F + 0.88F * (float)(HashCommon.mix((long)x0 << 32 ^ (long)z0 ^ 77L) >>> 8 & 255L) / 256.0F);

            if (!wood && !wet && bush != null && surface != null && hard == 0
               && bushes > of.length * (0.04F + 0.88F * (float)(HashCommon.mix((long)z0 << 32 ^ (long)x0 ^ 91L) >>> 8 & 255L) / 256.0F)) {
               // bushes are not as high as a voxel: from afar they are what colour the ground has
               set(t, col, top, bush);
               t.invalidateRock(col, top);
            }

            // so it is with height. A wood is a roof with air below: were one leaf in a voxel enough, it would be solid down to its ground, and
            // hang down a cliff like a curtain
            int[] leafy = new int[rank.length];
            int[] logs = new int[rank.length];
            int most = -1;

            for (int i = 0; !wet && !this.real && wood && i < of.length; i++) {
               short[] at = of[i] == null ? new short[0] : of[i].over[places[i]];

               for (int k = 0; k < at.length; k++) {
                  int vy = (floor + at[k] >> t.lvl) - t.voxelMinY - base;
                  if (vy >= 0 && vy < rank.length) {
                     BlockState s = of[i].states[places[i]][k];
                     if (s.getBlock() instanceof LeavesBlock) {
                        if (++leafy[vy] > (most < 0 ? 0 : leafy[most]) || most >= 0 && leafy[vy] == leafy[most] && vy > most) {
                           most = vy;
                        }
                     } else if (Woods.big(s)) {
                        logs[vy]++;
                     }
                  }
               }
            }

            float enough = 0.25F * of.length * step;

            for (int i = 0; i < of.length; i++) {
               LandTiles.Look look = of[i];
               if (look == null) {
                  continue;
               }

               int c = places[i];
               short[] over = look.over[c];
               boolean low = g.y() <= this.land.level.getSeaLevel() + 1;
               boolean own = low && this.land.ice.has(t.biomes[col]);

               for (int k = 0; !this.real && k < over.length && (!wet || g.top() - g.y() <= look.deep[c]); k++) {
                  BlockState s = look.states[c][k];
                  int vy = (floor + over[k] >> t.lvl) - t.voxelMinY;
                  int r = low && frozen(s, own) ? 0 : Woods.rank(s);
                  if (wood && !wet && vy >= base && vy - base < rank.length && vy - base != most && Woods.big(s)
                     && (s.getBlock() instanceof LeavesBlock ? leafy : logs)[vy - base] < enough) {
                     continue;
                  }

                  if (r > 2 && !s.is(Blocks.DIRT) && (wood || !Woods.big(s)) && (r == 3 || s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) && vy >= base && vy - base < rank.length) {
                     r = s.getBlock() instanceof LeavesBlock ? 4 : 3;
                     if ((vy != base || over[k] >= step / 2 || under && s.getBlock() instanceof LeavesBlock) && r > rank[vy - base]) {
                        rank[vy - base] = r;
                        set(t, col, vy, s);
                        t.invalidateRock(col, vy);
                        if (vy == base && base > 0 && surface != null) {
                           // leaves took the place of the ground: it shows below them, and not the rock under it
                           set(t, col, base - 1, surface);
                           t.invalidateRock(col, base - 1);
                        }
                     }
                  }
               }

               for (int kx = 0; wet && kx < look.under[c].length; kx++) {
                  int y = g.y() + look.under[c][kx];
                  int vy = (y >> t.lvl) - t.voxelMinY;
                  BlockState s = look.sunken[c][kx];
                  if ((!low || !frozen(s, own))
                     && y < g.top()
                     && vy < base
                     && vy >= 0
                     && vy < t.voxelsY
                     && s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                     set(t, col, vy, s);
                     t.invalidateRock(col, vy);
                  }
               }
            }
         }
      } else {
         this.missing = true;
         this.blank = true;
         this.lacking.add(t.biomes[col]);
         this.land.learn(t.biomes[col], x0 >> 4, z0 >> 4);
      }
   }

   /** One of two samples of a biome, or the one that has land as steep as this if neither has. */
   private LandTiles.Look like(LandTiles.Look[] some, int n, long h, float slope, boolean rock, int want) {
      LandTiles.Look a = some[(int)(h >>> 8 & 65535L) % n];
      LandTiles.Look b = some[(int)(h >>> 40 & 65535L) % n];
      LandTiles.Look best = b.unlike(slope, rock) < a.unlike(slope, rock) ? b : a;

      for (int i = 0; i < n && best.beyond(want) > 10; i++) {
         if (some[i].beyond(want) < best.beyond(want)) {
            best = some[i];
         }
      }

      if (rock && best.rock < 0.08F) {
         // it has no rock to tell what grows there
         for (int i = 0; i < n; i++) {
            if (some[i].rock > best.rock) {
               best = some[i];
            }
         }
      }

      return best;
   }

   private void stand(int cx, int cz, Ground[] ground, Woods.Things things, byte[] steep) {
      @SuppressWarnings("unchecked")
      Holder<Biome>[] biomes = new Holder[16];

      for (int q = 0; q < 16; q++) {
         int c = (q >> 2 << 2 | 2) << 4 | (q & 3) << 2 | 2;
         biomes[q] = this.land.biome((cx << 2) + (q & 3), QuartPos.fromBlock(ground[c].y()), (cz << 2) + (q >> 2));
      }

      boolean[] bare = new boolean[256];

      for (int c = 0; c < 256; c++) {
         bare[c] = bare(ground[c]);
      }

      this.land.stands.learn(biomes, ground, things, Stands.gentlest(steep), bare);
   }

   void learn(Holder<Biome> biome, int cx, int cz) {
      LandTiles.Look[] some = this.looks.computeIfAbsent(biome, b -> new LandTiles.Look[LOOKS]);
      this.land.open(true);

      try {
         // what is built somewhere does not grow there: beside it, then
         for (int i = 0; i < 9; i++) {
            int x = cx + new int[]{0, 2, -2, 0, 0, 5, -5, 0, 0}[i];
            int z = cz + new int[]{0, 0, 0, 2, -2, 0, 0, 5, -5}[i];
            if (!this.land.builds.built(x, z)) {
               if (some[0] == null && i == 0 || !(some[0] != null && known(some, x, z)) && this.within(biome, x, z)) {
                  this.study(some, x, z);
                  return;
               }

               if (some[0] != null) {
                  return;
               }
            }
         }
      } finally {
         FarGround.end();
      }
   }

   private void study(LandTiles.Look[] some, int cx, int cz) {
      Ground[] ground = new Ground[256];

      for (int i = 0; i < 256; i++) {
         ground[i] = FarGround.at((cx << 4) + (i & 15), (cz << 4) + (i >> 4));
      }

      Woods.Things things = this.land.woods.done(cx, cz);
      byte[] steep = this.land.steep(cx, cz);
      this.land.drifts.learn(cx, cz, ground, things, steep);
      this.stand(cx, cz, ground, things, steep);
      keep(some, of(ground, things, steep, cx, cz));
   }

   private boolean within(Holder<Biome> biome, int cx, int cz) {
      for (int i = 0; i < 4; i++) {
         int x = (cx << 4) + (i & 1) * 15;
         int z = (cz << 4) + (i >> 1) * 15;
         if (this.land.biome(QuartPos.fromBlock(x), QuartPos.fromBlock(FarGround.at(x, z).y()), QuartPos.fromBlock(z)) != biome) {
            return false;
         }
      }

      return true;
   }

   private static boolean known(LandTiles.Look[] some, int cx, int cz) {
      for (LandTiles.Look look : some) {
         if (look == null) {
            return false;
         }

         if (Math.abs(look.cx - cx) + Math.abs(look.cz - cz) < 12) {
            return true;
         }
      }

      return true;
   }

   private static void keep(LandTiles.Look[] some, LandTiles.Look look) {
      synchronized (some) {
         if (some[0] != null && OLD.contains(some[0])) {
            some[0] = look;
            return;
         }

         for (int i = 0; i < LOOKS; i++) {
            if (some[i] == null) {
               some[i] = look;
               return;
            }
         }
      }
   }

   private void remember(LodTile t, int cx, int cz, Ground[] ground, Woods.Things things) {
      Holder<Biome> b = this.land.biome((cx << 2) + 2, ground[136].y() >> 2, (cz << 2) + 2);
      LandTiles.Look[] some = this.looks.computeIfAbsent(b, k -> new LandTiles.Look[LOOKS]);
      if (!known(some, cx, cz) && !this.land.builds.built(cx, cz) && this.within(b, cx, cz)) {
         keep(some, of(ground, things, this.land.steep(cx, cz), cx, cz));
      }
   }

   /** What the ground shows when all has grown: features make podzol, mud and gravel of grass, and lay slabs on it. */
   private static BlockState[] skin(Ground[] ground, Woods.Things things) {
      BlockState[] skin = new BlockState[256];

      for (int c = 0; c < 256; c++) {
         skin[c] = ground[c].drawn().length == 0 ? STONE : ground[c].drawn()[0];
      }

      for (int pass = 0; pass < 2; pass++) {
         for (int k = 0; k < things.at().length; k++) {
            int c = things.at()[k] & 0xFF;
            int y = things.at()[k] >> 8;
            BlockState s = things.states()[k];
            if (pass == 0 ? y == ground[c].y() && s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) : y == ground[c].y() + 1 && slab(s)) {
               skin[c] = pass == 0 ? s : whole(s);
            }
         }
      }

      return skin;
   }

   private static LandTiles.Look of(Ground[] ground, Woods.Things things, byte[] steep, int cx, int cz) {
      short[][][] at = new short[2][256][0];
      BlockState[][][] states = new BlockState[2][256][0];
      int[][] n = new int[2][256];

      for (int pass = 0; pass < 2; pass++) {
         for (int k = 0; k < things.at().length; k++) {
            int c = things.at()[k] & 0xFF;
            int y = things.at()[k] >> 8;
            Ground g = ground[c];
            if (y > g.y() && (g.top() <= g.y() || !frozen(things.states()[k], false))) {
               int under = y <= g.top() ? 1 : 0;
               if (pass == 0) {
                  n[under][c]++;
               } else {
                  int i = --n[under][c];
                  at[under][c][i] = (short)(y - (under == 1 ? g.y() : Math.max(g.y(), g.top())));
                  states[under][c][i] = things.states()[k];
               }
            }
         }

         for (int c = 0; pass == 0 && c < 256; c++) {
            for (int u = 0; u < 2; u++) {
               at[u][c] = new short[n[u][c]];
               states[u][c] = new BlockState[n[u][c]];
            }
         }
      }

      int wetColumns = 0;
      short[] deep = new short[256];

      for (int c = 0; c < 256; c++) {
         deep[c] = (short)Math.max(0, ground[c].top() - ground[c].y());
         wetColumns += deep[c] > 0 ? 1 : 0;
      }

      int rock = 0;
      float up = 0.0F;

      for (int c = 0; c < 256; c++) {
         rock += rock(ground[c]) ? 1 : 0;
         int x = c & 15;
         int z = c >> 4;
         if (x < 8 && z < 8) {
            float a = (float)(ground[c + 8].y() - ground[c].y()) / 8.0F;
            float b = (float)(ground[c + 128].y() - ground[c].y()) / 8.0F;
            up += (float)Math.sqrt((double)(a * a + b * b)) / 64.0F;
         }
      }

      return look(at[0], states[0], at[1], states[1], wetColumns >= 128 ? deep : new short[256], skin(ground, things), steep, Math.min(up, 1.0F), (float)rock / 256.0F, cx, cz);
   }

   /** Voxy has one biome for the colours of a column. Near a border it is now this, now that one, so the colours run into each other. */
   private void tint(LodTile t) {
      Holder<Biome> one = t.biomes[0];
      boolean border = false;

      for (int i = 1; i < 1024 && !border; i++) {
         border = t.biomes[i] != one;
      }

      if (this.blend == 0 || !border && (this.blend >> t.lvl) == 0) {
         return;
      }

      int step = 1 << t.lvl;
      int spread = this.blend + step;

      for (int col = 0; col < 1024; col++) {
         if ((col & 31) == 0) {
            this.land.go();
         }

         int x = (t.voxelX + (col & 31)) * step + (step >> 1);
         int z = (t.voxelZ + (col >> 5)) * step + (step >> 1);
         long h = HashCommon.mix((long)x << 32 ^ (long)z & 4294967295L);
         int bx = (int)(((h & 65535L) - (h >>> 16 & 65535L)) * (long)spread >> 16);
         int bz = (int)(((h >>> 32 & 65535L) - (h >>> 48 & 65535L)) * (long)spread >> 16);
         int cx = (x + bx >> t.lvl) - t.voxelX;
         int cz = (z + bz >> t.lvl) - t.voxelZ;
         if (cx >= 0 && cz >= 0 && cx < 32 && cz < 32) {
            t.tints[col] = t.biomes[cz * 32 + cx];
         } else if (t.lvl < 2) {
            t.tints[col] = this.land.biome(QuartPos.fromBlock(x + bx), QuartPos.fromBlock(Math.max(this.land.level.getSeaLevel() - 1, t.colTop[col] + t.voxelMinY << t.lvl)), QuartPos.fromBlock(z + bz));
         }
      }
   }

   private void light(LodTile t) {
      int step = 1 << t.lvl;

      for (int col = 0; col < 1024; col++) {
         int from = col * t.voxelsY;
         int sky = 15;
         int surface = Integer.MIN_VALUE;
         boolean roof = false;

         for (int vy = t.voxelsY - 1; vy > t.colTop[col]; vy--) {
            t.light[from + vy] = 15;
         }

         for (int vy = t.colTop[col]; vy >= 0; vy--) {
            BlockState s = t.states[from + vy];
            if (s == null) {
               t.light[from + vy] = (byte)(roof ? Math.max(sky, 11) : Math.max(0, sky));
            } else {
               int own = Math.min(15, s.getLightEmission()) << 4;
               int here = roof ? Math.max(sky, 11) : Math.max(0, sky);
               if (s.getBlock() instanceof LeavesBlock) {
                  sky = Math.max(0, sky - 1);
                  here = Math.max(9, sky);
                  roof = true;
               } else if (s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
                  here = t.lvl == 0 ? 0 : Math.max(0, sky);
                  sky = 0;
                  roof = true;
               } else if (!s.getFluidState().isEmpty()) {
                  if (surface == Integer.MIN_VALUE) {
                     surface = vy;
                     int top = vy + t.voxelMinY << t.lvl;
                     sky -= step == 1 ? 1 : Math.floorMod(this.land.level.getSeaLevel() - 1 - top, step) + 1;
                  } else {
                     sky -= step;
                  }

                  here = Math.max(0, Math.min(14, sky + step - 1));
                  roof = false;
               }

               t.light[from + vy] = (byte)(own | here);
               if (vy <= t.rockTop[col]) {
                  Arrays.fill(t.light, from, from + vy + 1, (byte)0);
                  break;
               }
            }
         }
      }
   }

   private static LandTiles.Look look(
      short[][] over, BlockState[][] states, short[][] under, BlockState[][] sunken, short[] deep, BlockState[] skin, byte[] steep, float slope, float rock, int cx, int cz
   ) {
      byte[] off = new byte[256];
      byte[] kind = new byte[256];
      boolean[] tall = new boolean[256];
      BlockState[] bush = new BlockState[256];

      for (int c = 0; c < 256; c++) {
         for (int k = 0; k < states[c].length; k++) {
            if (over[c][k] >= Stands.TALL) {
               tall[c] |= Woods.big(states[c][k]);
            } else if (states[c][k].getBlock() instanceof LeavesBlock) {
               bush[c] = states[c][k];
            }
         }

         bush[c] = tall[c] ? null : bush[c];
      }

      Arrays.fill(off, (byte)-1);

      for (int c = 0; c < 256; c++) {
         off[steep[c] & 255] = 0;
         kind[c] = (byte)(skin[c].is(BlockTags.SNOW) || skin[c].is(BlockTags.ICE) ? 2 : (stony(skin[c]) ? 1 : 0));
      }

      for (int i = 1; i < 256; i++) {
         off[i] = (byte)Math.min(off[i] & 255, (off[i - 1] & 255) + 1);
      }

      for (int i = 254; i >= 0; i--) {
         off[i] = (byte)Math.min(off[i] & 255, (off[i + 1] & 255) + 1);
      }

      return new LandTiles.Look(over, states, under, sunken, deep, skin, steep, off, kind, Stands.gentlest(steep), tall, bush, slope, rock, cx, cz);
   }

   /** Off: how far each steepness is from the nearest in this chunk. Kind: 0 where its ground shows soil, 1 rock, 2 snow. */
   private static record Look(
      short[][] over, BlockState[][] states, short[][] under, BlockState[][] sunken, short[] deep, BlockState[] skin, byte[] steep, byte[] off, byte[] kind, byte[] gentle, boolean[] tall, BlockState[] bush, float slope, float rock, int cx, int cz
   ) {
      /** How far this steepness is from all that there is in this chunk. */
      int beyond(int want) {
         return this.off[want] & 255;
      }

      /** The column nearest to this one that is as steep, and on the same side of where rock begins. */
      int like(int c, int want, int cliff) {
         return this.like(c, want, cliff, -1);
      }

      /** The column nearest to this one that is under trees, where they stand on ground as steep; or -1. */
      int wooded(int c, int want) {
         if (this.tall[c] && Math.abs((this.gentle[c] & 255) - want) <= 10) {
            return c;
         }

         int best = -1;
         int least = Integer.MAX_VALUE;

         for (int i = 0; i < 256; i++) {
            if (this.tall[i]) {
               int far = Math.max(Math.abs((i & 15) - (c & 15)), Math.abs((i >> 4) - (c >> 4)));
               int cost = Math.max(0, Math.abs((this.gentle[i] & 255) - want) - 10) + far * 2;
               if (cost < least) {
                  least = cost;
                  best = i;
               }
            }
         }

         return best;
      }

      private boolean is(int c, int ground) {
         return ground < 0 ? this.kind[c] != 2 : this.kind[c] > 0 == ground > 0;
      }

      /** Ground: 1 where rock or snow is to be, 0 where soil is, -1 for whatever snow has not covered. */
      int like(int c, int want, int cliff, int ground) {
         int here = this.steep[c] & 255;
         if (Math.abs(here - want) <= 8 && here >= cliff == want >= cliff && this.is(c, ground)) {
            return c;
         }

         int best = c;
         int least = Integer.MAX_VALUE;

         for (int i = 0; i < 256; i++) {
            int s = this.steep[i] & 255;
            int far = Math.max(Math.abs((i & 15) - (c & 15)), Math.abs((i >> 4) - (c >> 4)));
            int cost = Math.max(0, Math.abs(s - want) - 8) * 2 + far + (s >= cliff == want >= cliff ? 0 : 60) + (this.is(i, ground) ? 0 : 200);
            if (cost < least) {
               least = cost;
               best = i;
            }
         }

         return best;
      }

      float unlike(float slope, boolean rock) {
         return Math.abs(Math.min(slope, 1.0F) - this.slope) + Math.abs((rock ? 1.0F : 0.0F) - this.rock);
      }
   }
}
