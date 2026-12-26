package farland;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;
import stilllife.ftfbridge.FarGround;

/** Draws tiles, one instance per thread: exactly what the game would build up to {@link #EXACT}, the same look farther out. */
public final class LandTiles implements AutoCloseable {
   public static final int LEVELS = 5;
   public static final int DEFAULT_BIOME_BLEND = 0;
   public static final int MAX_BIOME_BLEND = 32;
   /** The coarsest level made of real chunks. */
   public static final int EXACT = Integer.getInteger("farland.exact", 1);
   private static final int S = LodTile.SIZE;
   private static final BlockState STONE = Blocks.STONE.defaultBlockState();
   private static final BlockState WATER = Blocks.WATER.defaultBlockState();
   private static final int LOOKS = 6;
   /** Per biome some real chunks of it, for the tiles too far out to grow their own. */
   private static final Map<Land, Map<Holder<Biome>, Look[]>> SEEN = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

   /** Things over the ground (or water) of a chunk and those under its water: per column heights over what they stand on, from the top down. */
   private record Look(short[][] over, BlockState[][] states, short[][] under, BlockState[][] sunken, boolean[] wet) {
   }

   private final Land land;
   private final Map<Holder<Biome>, Look[]> looks;
   private final LodTile[] spare = new LodTile[4];
   private boolean trees = true;
   private boolean missing;

   public LandTiles(Land land) {
      this.land = land;
      this.looks = looks(land);
   }

   private static Map<Holder<Biome>, Look[]> looks(Land land) {
      synchronized (SEEN) {
         Map<Holder<Biome>, Look[]> m = SEEN.get(land);
         if (m == null) {
            SEEN.put(land, m = new ConcurrentHashMap<>());
            load(land, m);
         }

         return m;
      }
   }

   // How a biome looks does not depend on the seed: what was learned in one world is known in the next, until the mods change.

   private static final int LOOKS_VERSION = 2;
   private static final int SAVED = 3;

   private static java.nio.file.Path file() {
      return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("farland-looks.bin");
   }

   private static String mods(Land land) {
      StringBuilder b = new StringBuilder();
      net.neoforged.fml.ModList.get().getMods().stream().map(m -> m.getModId() + m.getVersion()).sorted().forEach(b::append);
      land.level.getServer().getPackRepository().getSelectedIds().stream().sorted().forEach(b::append);
      return Integer.toHexString(b.toString().hashCode()) + "-" + b.length();
   }

   private static void load(Land land, Map<Holder<Biome>, Look[]> into) {
      java.nio.file.Path file = file();
      if (!java.nio.file.Files.exists(file)) {
         return;
      }

      try (var in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.util.zip.GZIPInputStream(java.nio.file.Files.newInputStream(file)), 1 << 16))) {
         if (in.readInt() != LOOKS_VERSION || !in.readUTF().equals(mods(land))) {
            return;
         }

         BlockState[] states = new BlockState[in.readInt()];
         var blocks = land.level.holderLookup(net.minecraft.core.registries.Registries.BLOCK);
         for (int i = 0; i < states.length; i++) {
            states[i] = net.minecraft.commands.arguments.blocks.BlockStateParser.parseForBlock(blocks, in.readUTF(), false).blockState();
         }

         int n = in.readInt();
         for (int i = 0; i < n; i++) {
            var id = net.minecraft.resources.ResourceLocation.parse(in.readUTF());
            Look[] some = new Look[LOOKS];
            int k = in.readInt();
            for (int j = 0; j < k; j++) {
               short[][][] at = new short[2][256][];
               BlockState[][][] of = new BlockState[2][256][];
               boolean[] wet = new boolean[256];
               for (int c = 0; c < 256; c++) {
                  wet[c] = in.readBoolean();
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

               some[j] = new Look(at[0], of[0], at[1], of[1], wet);
            }

            land.biomes.getHolder(id).ifPresent(b -> into.put(b, some));
         }

         Farland.LOG.info("[farland] {} biomes' looks known from before", into.size());
      } catch (java.io.IOException | com.mojang.brigadier.exceptions.CommandSyntaxException | RuntimeException e) {
         into.clear();
         Farland.LOG.info("[farland] Biomes' looks are learned anew ({})", e.toString());
      }
   }

   /** Written when a world is left. */
   static void save(Land land) {
      Map<Holder<Biome>, Look[]> looks = SEEN.get(land);
      if (looks == null || looks.isEmpty()) {
         return;
      }

      java.nio.file.Path file = file();
      java.nio.file.Path temp = file.resolveSibling("farland-looks.tmp");
      try {
         Map<Holder<Biome>, List<Look>> all = new java.util.HashMap<>();
         java.util.Map<BlockState, Integer> numbers = new java.util.IdentityHashMap<>();
         List<BlockState> states = new java.util.ArrayList<>();
         looks.forEach((b, some) -> {
            List<Look> list = new java.util.ArrayList<>();
            for (int i = 0; i < SAVED && some[i] != null; i++) {
               list.add(some[i]);
               for (BlockState[][] of : List.of(some[i].states, some[i].sunken)) {
                  for (BlockState[] column : of) {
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
               all.put(b, list);
            }
         });
         try (var out = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.util.zip.GZIPOutputStream(java.nio.file.Files.newOutputStream(temp)), 1 << 16))) {
            out.writeInt(LOOKS_VERSION);
            out.writeUTF(mods(land));
            out.writeInt(states.size());
            for (BlockState s : states) {
               out.writeUTF(net.minecraft.commands.arguments.blocks.BlockStateParser.serialize(s));
            }

            out.writeInt(all.size());
            for (var e : all.entrySet()) {
               out.writeUTF(e.getKey().unwrapKey().get().location().toString());
               out.writeInt(e.getValue().size());
               for (Look look : e.getValue()) {
                  for (int c = 0; c < 256; c++) {
                     out.writeBoolean(look.wet[c]);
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
               }
            }
         }

         java.nio.file.Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
      } catch (java.io.IOException | RuntimeException e) {
         Farland.LOG.info("[farland] Biomes' looks could not be kept ({})", e.toString());
      }
   }

   public LandTiles withTrees(boolean on) {
      this.trees = on;
      return this;
   }

   public LandTiles withBiomeBlend(int blocks) {
      return this;
   }

   public void releaseScratch() {
      Arrays.fill(this.spare, null);
   }

   @Override
   public void close() {
      FarGround.end();
   }

   /** The last group is without the trees of some biome: draw it again a little later. */
   public boolean unfinished() {
      return this.missing;
   }

   public LodTile[] generateGroup(int lvl, int groupX, int groupZ) {
      return this.generateGroup(lvl, groupX, groupZ, false);
   }

   /** Quick: the look of the land instead of its own trees, for land that is drawn exactly a little later. */
   public LodTile[] generateGroup(int lvl, int groupX, int groupZ, boolean quick) {
      boolean exact = lvl <= EXACT && !quick;
      LodTile[] out = new LodTile[4];
      this.missing = false;
      try {
         if (!this.land.open(exact)) {
            throw new IllegalStateException("not a FreeTerraForged world");
         }

         for (int i = 0; i < 4; i++) {
            LodTile t = new LodTile(lvl, (groupX * 2 + (i & 1)) * S, (groupZ * 2 + (i >> 1)) * S, S, this.land.minY >> lvl, this.land.height >> lvl, this.spare[i], true);
            if (exact) {
               this.exact(t);
            } else {
               FarGround.sheet(t.voxelX << lvl, t.voxelZ << lvl, 1 << lvl, S);
               this.coarse(t);
            }

            this.light(t);
            if (exact) {
               for (var e : this.lit.int2IntEntrySet()) {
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

   /** Places in caves and how bright they are. */
   private final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap lit = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();

   private void hollow(LodTile t, int cx, int cz, stilllife.ftfbridge.FarCaves.Cut cut) {
      // a far block is empty where most of the real ones are
      var n = new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
      for (int i = 0; i < cut.at().length; i++) {
         int x = (cx << 4) + (cut.at()[i] & 15);
         int z = (cz << 4) + (cut.at()[i] >> 4 & 15);
         int at = t.blockIndex(x, cut.at()[i] >> 8, z);
         if (at >= 0 && n.addTo(at, 1) + 1 == (t.lvl == 0 ? 1 : 5)) {
            int vy = at % t.voxelsY;
            int col = at / t.voxelsY;
            t.states[at] = cut.wet()[i] ? WATER : null;
            t.invalidateRock(col, vy);
            this.lit.put(at, Math.max(0, 15 - cut.dark()[i]));
            // what grew on it goes with it
            for (int up = vy + 1; vy + 3 >= up && up <= t.colTop[col] && !this.lit.containsKey(up + col * t.voxelsY); up++) {
               BlockState s = t.states[up + col * t.voxelsY];
               if (s == null || Woods.rank(s) > 2 || !s.getFluidState().isEmpty()) {
                  break;
               }

               t.states[up + col * t.voxelsY] = null;
            }

            while (t.colTop[col] >= 0 && t.states[t.colTop[col] + col * t.voxelsY] == null) {
               t.colTop[col]--;
            }
         }
      }

      // its walls are of the rock there
      for (var e : this.lit.int2IntEntrySet()) {
         int at = e.getIntKey();
         int col = at / t.voxelsY;
         int vy = at % t.voxelsY;
         for (int i = 0; i < 6; i++) {
            int x = (col & S - 1) + (i == 0 ? 1 : i == 1 ? -1 : 0);
            int z = (col >> 5) + (i == 2 ? 1 : i == 3 ? -1 : 0);
            int y = vy + (i == 4 ? 1 : i == 5 ? -1 : 0);
            if (x < 0 || z < 0 || x >= S || z >= S || y < 0 || y >= t.voxelsY) {
               continue;
            }

            int c = x + z * S;
            int wall = y + c * t.voxelsY;
            if (t.states[wall] == STONE && !this.lit.containsKey(wall)) {
               BlockState rock = FarGround.rockAt(t.voxelX + x << t.lvl, y + t.voxelMinY << t.lvl, t.voxelZ + z << t.lvl);
               if (rock != STONE) {
                  t.states[wall] = rock;
                  t.invalidateRock(c, y);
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
      FarGround.Ground[] ground = new FarGround.Ground[256];
      for (int cz = z0 >> 4; cz < (z0 >> 4) + chunks; cz++) {
         for (int cx = x0 >> 4; cx < (x0 >> 4) + chunks; cx++) {
            Woods.Things things = this.trees ? this.land.woods.done(cx, cz) : null;
            for (int i = 0; i < 256; i++) {
               int x = (cx << 4) + (i & 15);
               int z = (cz << 4) + (i >> 4);
               FarGround.Ground g = ground[i] = FarGround.at(x, z);
               if ((x & step - 1) != 0 || (z & step - 1) != 0) {
                  continue;
               }

               int col = (x >> t.lvl) - t.voxelX + ((z >> t.lvl) - t.voxelZ) * S;
               t.biomes[col] = t.tints[col] = this.land.biome(QuartPos.fromBlock(x), QuartPos.fromBlock(g.y()), QuartPos.fromBlock(z));
               int rock = (g.y() - g.drawn().length >> t.lvl) - t.voxelMinY;
               int from = col * t.voxelsY;
               Arrays.fill(t.states, from, from + Math.max(0, Math.min(t.voxelsY, rock + 1)), STONE);
               t.rockTop[col] = rock;
               t.colTop[col] = Math.max(t.colTop[col], rock);
            }

            // the highest block of a far one shows, solid before not: as Voxy makes its own coarser levels, near enough
            for (int i = 0; i < 256; i++) {
               FarGround.Ground g = ground[i];
               int col = ((cx << 4) + (i & 15) >> t.lvl) - t.voxelX + (((cz << 4) + (i >> 4) >> t.lvl) - t.voxelZ) * S;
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
            }
         }
      }

      this.lit.clear();
      for (int cz = z0 >> 4; cz < (z0 >> 4) + chunks; cz++) {
         for (int cx = x0 >> 4; cx < (x0 >> 4) + chunks; cx++) {
            var cut = this.land.cut(cx, cz);
            if (cut != null) {
               this.hollow(t, cx, cz, cut);
            }
         }
      }

      for (int top : t.colTop) {
         t.maxSolidY = Math.max(t.maxSolidY, top);
      }
   }

   /** Which of the blocks in a far one shows, as Voxy decides it: what lets least light through, leaves too, then the highest. */
   private static byte merge(BlockState s, int y, int lvl) {
      int shut = s.getBlock() instanceof LeavesBlock ? 15 : Math.min(15, s.getLightBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
      return (byte)((shut + 1 << lvl) + (y & (1 << lvl) - 1));
   }

   private void show(LodTile t, byte[] rank, int col, int y, BlockState s) {
      int vy = (y >> t.lvl) - t.voxelMinY;
      if (vy < 0 || vy >= t.voxelsY) {
         return;
      }

      int at = vy + col * t.voxelsY;
      if (t.lvl == 0) {
         set(t, col, vy, s.isAir() ? null : s);
         return;
      }

      byte r = merge(s, y, t.lvl);
      if (!s.isAir() && r >= rank[at]) {
         rank[at] = r;
         set(t, col, vy, s);
         t.invalidateRock(col, vy);
      }
   }

   private void things(LodTile t, byte[] rank, int cx, int cz, FarGround.Ground[] ground, Woods.Things things) {
      for (int k = 0; k < things.at().length; k++) {
         int at = things.at()[k];
         int col = ((cx << 4) + (at & 15) >> t.lvl) - t.voxelX + (((cz << 4) + (at >> 4 & 15) >> t.lvl) - t.voxelZ) * S;
         BlockState s = things.states()[k];
         int y = at >> 8;
         if (t.lvl > 0 && y <= ground[at & 255].y() && !s.isAir()) {
            // a changed ground block takes the place of the one drawn there
            int vy = (y >> t.lvl) - t.voxelMinY;
            if (vy >= 0 && vy < t.voxelsY && rank[vy + col * t.voxelsY] == merge(s, y, t.lvl)) {
               t.states[vy + col * t.voxelsY] = s;
               continue;
            }
         }

         this.show(t, rank, col, y, s);
      }
   }

   private void coarse(LodTile t) {
      int step = 1 << t.lvl;
      int half = step >> 1;
      FarGround.Ground[] ground = new FarGround.Ground[S * S];
      for (int col = 0; col < S * S; col++) {
         int x = (t.voxelX + (col & S - 1) << t.lvl) + half;
         int z = (t.voxelZ + (col >> 5) << t.lvl) + half;
         FarGround.Ground g = ground[col] = FarGround.coarse(x, z);
         t.biomes[col] = t.tints[col] = this.land.biome(QuartPos.fromBlock(x), QuartPos.fromBlock(g.y()), QuartPos.fromBlock(z));
      }

      float[] slope = new float[S * S];
      for (int col = 0; col < S * S; col++) {
         FarGround.Ground g = ground[col];
         int cx = col & S - 1;
         int cz = col >> 5;
         int low = g.y();
         low = Math.min(low, ground[Math.max(cx - 1, 0) + cz * S].y());
         low = Math.min(low, ground[Math.min(cx + 1, S - 1) + cz * S].y());
         low = Math.min(low, ground[cx + Math.max(cz - 1, 0) * S].y());
         low = Math.min(low, ground[cx + Math.min(cz + 1, S - 1) * S].y());
         if (cx == 0 || cz == 0 || cx == S - 1 || cz == S - 1) {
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
            set(t, col, vy, d < g.drawn().length && d >= 0 && (d < 4 || g.drawn()[d] != STONE) ? g.drawn()[d] : FarGround.rockAt(x, vy + t.voxelMinY << t.lvl, z));
         }

         BlockState cover = g.drawn().length == 0 ? STONE : g.drawn()[0];
         slope[col] = slope(ground, col, step);
         if (slope[col] >= 1.4F && cover.is(Blocks.SNOW_BLOCK)) {
            // snow slides off there
            int d = 1;
            while (d < g.drawn().length && g.drawn()[d].is(Blocks.SNOW_BLOCK)) {
               d++;
            }

            cover = d < g.drawn().length ? g.drawn()[d] : FarGround.rockAt(x, g.y() - d, z);
         }

         set(t, col, top, cover);
         for (int vy = top + 1; vy <= (g.top() >> t.lvl) - t.voxelMinY; vy++) {
            set(t, col, vy, WATER);
         }

         if (g.top() > g.y() && (g.top() >> t.lvl) - t.voxelMinY == top) {
            // shallow water shows, not its bed
            set(t, col, top, WATER);
         }
      }

      if (this.trees) {
         for (int col = 0; col < S * S; col++) {
            this.look(t, ground[col], col, slope[col]);
         }

         this.trunks(t, ground);
         this.ice(t, ground);
      }

      for (int top : t.colTop) {
         t.maxSolidY = Math.max(t.maxSolidY, top);
      }
   }

   /** Ice of the sea, which is drawn from the seed: a sample chunk's bergs would stand where there are none. */
   private static boolean frozen(BlockState s, boolean own) {
      return s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE) || own && s.is(net.minecraft.tags.BlockTags.ICE);
   }

   private void ice(LodTile t, FarGround.Ground[] ground) {
      int step = 1 << t.lvl;
      int x0 = t.voxelX << t.lvl;
      int z0 = t.voxelZ << t.lvl;
      int sea = this.land.level.getSeaLevel() - 1;
      int base = (sea >> t.lvl) - t.voxelMinY;
      Holder<Biome> berg = null;
      @SuppressWarnings("unchecked")
      Holder<Biome>[] above = new Holder[S * S];
      for (int col = 0; col < S * S; col++) {
         if (ground[col].y() > sea + 2) {
            continue;
         }

         // the game asks at the surface: the bed can be another biome
         int four = col & ~(3 << 5 | 3);
         Holder<Biome> b = above[four];
         if (b == null) {
            above[four] = b = this.land.biome(x0 + ((four & S - 1) + 2 << t.lvl) >> 2, sea >> 2, z0 + ((four >> 5) + 2 << t.lvl) >> 2);
         }

         if (!this.land.ice.has(b)) {
            continue;
         }

         if (berg == null && this.land.ice.bergs(b)) {
            berg = b;
         }

         int x = x0 + ((col & S - 1) << t.lvl) + step / 2;
         int z = z0 + ((col >> 5) << t.lvl) + step / 2;
         if (this.land.ice.sheet(b, x, z)) {
            this.freeze(t, col, base, sea + SHEET, Blocks.PACKED_ICE.defaultBlockState());
         }
      }

      if (berg == null) {
         return;
      }

      int[] n = new int[S * S];
      int[] high = new int[S * S];
      BlockState[] states = new BlockState[S * S];
      int size = S << t.lvl;
      for (int cz = (z0 >> 4) - 1; cz <= z0 + size >> 4; cz++) {
         for (int cx = (x0 >> 4) - 1; cx <= x0 + size >> 4; cx++) {
            Ice.Bergs b = this.land.ice.at(cx, cz, berg);
            for (int k = 0; k < b.at().length; k++) {
               int x = (cx - 1 << 4) + (b.at()[k] & 63) - x0;
               int z = (cz - 1 << 4) + (b.at()[k] >> 6 & 63) - z0;
               if (x >= 0 && z >= 0 && x < size && z < size) {
                  int col = (z >> t.lvl) * S + (x >> t.lvl);
                  n[col]++;
                  high[col] += b.at()[k] >> 12;
                  states[col] = b.states()[k];
               }
            }
         }
      }

      for (int col = 0; col < S * S; col++) {
         if (n[col] * 3 >= step * step && ground[col].y() <= sea) {
            this.freeze(t, col, base, high[col] / n[col], states[col]);
         }
      }
   }

   private static final int SHEET = 3;

   private void freeze(LodTile t, int col, int base, int top, BlockState s) {
      int half = 1 << t.lvl >> 1;
      for (int vy = base; vy == base || (vy + t.voxelMinY << t.lvl) + half <= top + 1; vy++) {
         set(t, col, vy, s);
         t.invalidateRock(col, vy);
      }
   }

   /** A trunk is too thin for far blocks: where a crown stands alone, or at the edge of a wood, it would hang in the air. */
   private void trunks(LodTile t, FarGround.Ground[] ground) {
      for (int col = 0; col < S * S; col++) {
         int base = (Math.max(ground[col].y(), ground[col].top()) >> t.lvl) - t.voxelMinY;
         int vy = base + 1;
         while (vy <= t.colTop[col] && t.states[vy + col * t.voxelsY] == null) {
            vy++;
         }

         if (vy > t.colTop[col] || vy == base + 1) {
            continue;
         }

         int x = col & S - 1;
         int z = col >> 5;
         int beside = 0;
         beside += x == 0 || t.states[vy + (col - 1) * t.voxelsY] != null ? 1 : 0;
         beside += x == S - 1 || t.states[vy + (col + 1) * t.voxelsY] != null ? 1 : 0;
         beside += z == 0 || t.states[vy + (col - S) * t.voxelsY] != null ? 1 : 0;
         beside += z == S - 1 || t.states[vy + (col + S) * t.voxelsY] != null ? 1 : 0;
         // on a steep slope the next columns' ground is beside it: no gap to be seen
         if (beside > 1 || (vy - base << t.lvl) > 40) {
            continue;
         }

         // a trunk as wide as a far block is a pillar: the crown goes down instead, and wood is seen at its foot only where blocks are small
         BlockState crown = t.states[vy + col * t.voxelsY];
         BlockState trunk = t.lvl > 2 || vy - base < 3 ? null : this.trunk(t.biomes[col]);
         for (int y = base + 1; y < vy; y++) {
            set(t, col, y, trunk != null && y == base + 1 ? trunk : crown);
         }
      }
   }

   private final Map<Holder<Biome>, java.util.Optional<BlockState>> trunks = new java.util.IdentityHashMap<>();

   /** The upright log there is most of in a biome. */
   private @Nullable BlockState trunk(Holder<Biome> biome) {
      return this.trunks.computeIfAbsent(biome, b -> {
         Map<BlockState, Integer> n = new java.util.IdentityHashMap<>();
         Look[] some = this.looks.get(b);
         for (int i = 0; some != null && i < LOOKS && some[i] != null; i++) {
            for (BlockState[] column : some[i].states) {
               for (BlockState s : column) {
                  if (s.is(net.minecraft.tags.BlockTags.LOGS)
                     && (!s.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS)
                        || s.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AXIS) == net.minecraft.core.Direction.Axis.Y)) {
                     n.merge(s, 1, Integer::sum);
                  }
               }
            }
         }

         return n.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey);
      }).orElse(null);
   }

   /** Blocks up per block along. */
   private static float slope(FarGround.Ground[] ground, int col, int step) {
      int x = col & S - 1;
      int z = col >> 5;
      int x0 = Math.max(x - 1, 0);
      int x1 = Math.min(x + 1, S - 1);
      int z0 = Math.max(z - 1, 0);
      int z1 = Math.min(z + 1, S - 1);
      float a = (float)(ground[x1 + z * S].y() - ground[x0 + z * S].y()) / ((x1 - x0) * step);
      float b = (float)(ground[x + z1 * S].y() - ground[x + z0 * S].y()) / ((z1 - z0) * step);
      return (float)Math.sqrt(a * a + b * b);
   }

   private void look(LodTile t, FarGround.Ground g, int col, float slope) {
      boolean wet = g.top() > g.y();
      int floor = Math.max(g.y(), g.top());
      int step = 1 << t.lvl;
      int x0 = t.voxelX + (col & S - 1) << t.lvl;
      int z0 = t.voxelZ + (col >> 5) << t.lvl;
      Look[] some = this.looks.get(t.biomes[col]);
      if (some == null || some[0] == null) {
         // bare for now; the tile is drawn again when the biome's look is known
         this.missing = true;
         this.land.learn(t.biomes[col], x0 >> 4, z0 >> 4);
         return;
      }

      int n = 0;
      while (n < LOOKS && some[n] != null) {
         n++;
      }

      int[] rank = new int[t.voxelsY > 64 ? 64 : t.voxelsY];
      int base = (floor >> t.lvl) - t.voxelMinY;
      int tries = Math.min(4, step);
      // trees get fewer from 0.8 on, and steeper than one block up per block nothing takes root: the samples come from level land
      if (!wet && (slope >= 1.0F || slope >= 0.8F && (it.unimi.dsi.fastutil.HashCommon.mix((long)(x0 >> 3) << 32 ^ z0 >> 3) & 255) < (slope - 0.7F) * 850.0F)) {
         return;
      }

      for (int i = 0; i < tries * tries; i++) {
         int x = x0 + (i % tries) * step / tries;
         int z = z0 + (i / tries) * step / tries;
         long h = it.unimi.dsi.fastutil.HashCommon.mix((long)(x >> 4) << 32 ^ z >> 4);
         Look look = some[(int)(h >>> 8 & 0xFFFF) % n];
         // each chunk shifted by its own amount: seen every few blocks, always the same trees would stand in rows
         int c = (z + (int)(h >>> 28) & 15) << 4 | x + (int)(h >>> 24) & 15;
         short[] over = look.over[c];
         boolean low = g.y() <= this.land.level.getSeaLevel() + 1;
         boolean own = low && this.land.ice.has(t.biomes[col]);
         for (int k = 0; k < over.length && (!wet || look.wet[c]); k++) {
            BlockState s = look.states[c][k];
            int vy = (floor + over[k] >> t.lvl) - t.voxelMinY;
            int r = low && frozen(s, own) ? 0 : Woods.rank(s);
            // grass, flowers and slabs are smaller than a far block
            if (r <= 2 || r != 3 && !s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO) || vy < base || vy - base >= rank.length) {
               continue;
            }

            // leaves before trunks from afar: a trunk is one block of sixteen
            r = s.getBlock() instanceof LeavesBlock ? 4 : 3;
            if (vy == base && over[k] < step / 2 || r <= rank[vy - base]) {
               continue;
            }

            rank[vy - base] = r;
            set(t, col, vy, s);
            t.invalidateRock(col, vy);
         }

         // reefs, as far as there is water over them
         for (int k = 0; wet && k < look.under[c].length; k++) {
            int y = g.y() + look.under[c][k];
            int vy = (y >> t.lvl) - t.voxelMinY;
            BlockState s = look.sunken[c][k];
            if (!(low && frozen(s, own)) && y < g.top() && vy < base && vy >= 0 && vy < t.voxelsY && s.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)) {
               set(t, col, vy, s);
               t.invalidateRock(col, vy);
            }
         }
      }
   }

   /** The first real chunk of a biome: the one that was asked for. */
   void learn(Holder<Biome> biome, int cx, int cz) {
      Look[] some = this.looks.computeIfAbsent(biome, b -> new Look[LOOKS]);
      if (some[0] != null) {
         return;
      }

      this.land.open(true);
      try {
         FarGround.Ground[] ground = new FarGround.Ground[256];
         for (int i = 0; i < 256; i++) {
            ground[i] = FarGround.at((cx << 4) + (i & 15), (cz << 4) + (i >> 4));
         }

         Look look = of(ground, this.land.woods.done(cx, cz));
         synchronized (some) {
            if (some[0] == null) {
               some[0] = look;
            }
         }
      } finally {
         FarGround.end();
      }
   }

   private void remember(LodTile t, int cx, int cz, FarGround.Ground[] ground, Woods.Things things) {
      Holder<Biome> b = this.land.biome((cx << 2) + 2, ground[136].y() >> 2, (cz << 2) + 2);
      Look[] some = this.looks.computeIfAbsent(b, k -> new Look[LOOKS]);
      if (some[LOOKS - 1] != null || this.land.biome(cx << 2, ground[0].y() >> 2, cz << 2) != b
         || this.land.biome((cx << 2) + 3, ground[255].y() >> 2, (cz << 2) + 3) != b) {
         return;
      }

      synchronized (some) {
         for (int i = 0; i < LOOKS; i++) {
            if (some[i] == null) {
               some[i] = of(ground, things);
               return;
            }
         }
      }
   }

   private static Look of(FarGround.Ground[] ground, Woods.Things things) {
      short[][][] at = new short[2][256][0];
      BlockState[][][] states = new BlockState[2][256][0];
      int[][] n = new int[2][256];
      for (int pass = 0; pass < 2; pass++) {
         for (int k = 0; k < things.at().length; k++) {
            int c = things.at()[k] & 255;
            int y = things.at()[k] >> 8;
            FarGround.Ground g = ground[c];
            if (y <= g.y() || g.top() > g.y() && frozen(things.states()[k], false)) {
               // (ice of the sea is drawn from the seed; from a coast's sample it would lie on the hills)
               continue;
            }

            int under = y <= g.top() ? 1 : 0;
            if (pass == 0) {
               n[under][c]++;
            } else {
               int i = --n[under][c];
               at[under][c][i] = (short)(y - (under == 1 ? g.y() : Math.max(g.y(), g.top())));
               states[under][c][i] = things.states()[k];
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
      boolean[] wet = new boolean[256];
      for (int c = 0; c < 256; c++) {
         wet[c] = ground[c].top() > ground[c].y();
         wetColumns += wet[c] ? 1 : 0;
      }

      // trees from a shore are none for the sea
      return new Look(at[0], states[0], at[1], states[1], wetColumns >= 128 ? wet : new boolean[256]);
   }

   /**
    * Light falls from above; leaves and water take some of it, and under a roof some comes in from the side. By depth in
    * blocks, so that all levels are as bright. What does not fill its place (slabs, snow, plants) is lit itself.
    */
   private void light(LodTile t) {
      int step = 1 << t.lvl;
      for (int col = 0; col < S * S; col++) {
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
               continue;
            }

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
                  // the far block reaches over the water it stands for
                  int top = vy + t.voxelMinY << t.lvl;
                  sky -= step == 1 ? 1 : Math.floorMod(this.land.level.getSeaLevel() - 1 - top, step) + 1;
               } else {
                  sky -= step;
               }

               // the light of the highest water in it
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
