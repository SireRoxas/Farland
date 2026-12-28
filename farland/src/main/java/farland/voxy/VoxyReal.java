package farland.voxy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import farland.Farland;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.LongPredicate;
import me.cortex.voxy.client.core.AbstractRenderPipeline;
import me.cortex.voxy.client.core.NormalRenderPipeline;
import me.cortex.voxy.client.core.rendering.Viewport;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.other.Mapper;
import me.cortex.voxy.common.world.other.Mapper.BiomeEntry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.BlockPos.MutableBlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HalfTransparentBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryUtil;

public final class VoxyReal {
   private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.real", "true"));
   private static boolean on = true;
   static final double PIXELS = 3.5;
   static final int MOST = 320;
   private static final int KEPT = 500;
   private static final int STRIDE = 28;
   public static final int BINDING = 21;
   private static final int GRID = 64;
   private static volatile WorldEngine engine;
   private static volatile LongPredicate done = k -> false;
   private static volatile long[] wanted = new long[0];
   private static volatile int generation;
   private static final Long2ObjectOpenHashMap<VoxyReal.Tile> TILES = new Long2ObjectOpenHashMap();
   private static final LongOpenHashSet ASKED = new LongOpenHashSet();
   private static final ConcurrentLinkedQueue<VoxyReal.Mesh> READY = new ConcurrentLinkedQueue<>();
   private static final List<VoxyReal.Tile> SHOWN = new ArrayList<>();
   private static final List<long[]> SHOWN_AT = new ArrayList<>();
   private static final Set<VoxyReal.Tile> NEAR = Collections.newSetFromMap(new IdentityHashMap<>());
   private static ThreadPoolExecutor pool;
   private static long frame;
   private static int program;
   private static int grid;
   private static int indices;
   private static int indexed;
   private static boolean gridEmpty;
   private static boolean broken;
   private static volatile byte[] waters = new byte[0];
   private static int last = -1;
   static final String SHARED = "layout(binding = 21, std140) uniform FarlandReal {\n    ivec4 farlandFrom;\n    uvec4 farlandSolid[32];\n    uvec4 farlandClear[32];\n};\n#ifdef TRANSLUCENT\n#define farlandTiles farlandClear\n#else\n#define farlandTiles farlandSolid\n#endif\n\n";
   static final String LEAVE_OUT = "layout(binding = 21, std140) uniform FarlandReal {\n    ivec4 farlandFrom;\n    uvec4 farlandSolid[32];\n    uvec4 farlandClear[32];\n};\n#ifdef TRANSLUCENT\n#define farlandTiles farlandClear\n#else\n#define farlandTiles farlandSolid\n#endif\n\nbool farlandLeftOut(uvec2 at) {\n    uint lvl = getLoDLevel(at);\n    if (lvl > 2u) return false;\n    ivec2 from = (getLoDPosition(at).xz << lvl) - farlandFrom.xy;\n    int size = 1 << lvl;\n    if (any(lessThan(from, ivec2(0))) || any(greaterThan(from + size, ivec2(64)))) return false;\n    for (int z = 0; z < size; z++) {\n        for (int x = 0; x < size; x++) {\n            uint bit = uint(from.x + x + (from.y + z) * 64);\n            if ((farlandTiles[bit >> 7u][(bit >> 5u) & 3u] & (1u << (bit & 31u))) == 0u) return false;\n        }\n    }\n    return true;\n}\n\n";
   private static final String FRAGMENT = "#version 450 core\nlayout(location = 0) in vec4 tint;\nlayout(location = 1) in vec2 uv;\nlayout(location = 2) in flat int kind;\nlayout(binding = 0) uniform sampler2D blocks;\nlayout(location = 0) out vec4 colour;\nvoid main() {\n    vec4 c = kind == 2 ? textureLod(blocks, uv, 0.0) : texture(blocks, uv);\n    if (kind == 1 && c.a < 0.5 || kind == 2 && c.a < 0.1) discard;\n    // the lowest bits tell Voxy that this has its shadows already\n    colour = kind == 3 ? c * tint : vec4(c.rgb * tint.rgb, 1.0 / 255.0);\n}\n";
   private static volatile boolean complained;

   private static boolean closed(long key) {
      int x = (int)(key >> 32);
      int z = (int)key;
      return done.test(key(x - 1, z)) && done.test(key(x + 1, z)) && done.test(key(x, z - 1)) && done.test(key(x, z + 1));
   }

   private VoxyReal() {
   }

   static void start(WorldEngine world, LongPredicate drawn) {
      generation++;
      waters = new byte[0];
      engine = world;
      done = drawn;
      wanted = new long[0];
   }

   static void stop() {
      generation++;
      engine = null;
      wanted = new long[0];
   }

   static void want(long[] tiles) {
      wanted = tiles;
   }

   static boolean drawn(int x, int z) {
      return done.test(key(x, z));
   }

   static boolean water(int block) {
      byte[] known = waters;
      if (block >= known.length || known[block] == 0) {
         WorldEngine world = engine;
         if (world == null) {
            return false;
         }

         byte is = (byte)(world.getMapper().getBlockStateFromBlockId(block).is(Blocks.WATER) ? 2 : 1);
         synchronized (VoxyReal.class) {
            known = waters.length > block ? (byte[])waters.clone() : Arrays.copyOf(waters, block * 2 + 64);
            known[block] = is;
            waters = known;
         }
      }

      return known[block] == 2;
   }

   static int shown() {
      return SHOWN.size();
   }

   static long key(int x, int z) {
      return (long)x << 32 | (long)z & 4294967295L;
   }

   /** Whether what is near has the greater depth. */
   private static boolean reverse;

   public static void begin(AbstractRenderPipeline pipeline) {
      if (ON) {
         reverse = pipeline.properties.isReverseZ();
         on = true;
         frame++;
         SHOWN.clear();
         SHOWN_AT.clear();
         NEAR.clear();
         Vec3 eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
         double own = (double)Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 + 32.0;
         WorldEngine world = engine;
         long[] want = wanted;
         boolean use = on && !broken && world != null && want.length > 0 && pipeline instanceof NormalRenderPipeline
            && (Voxys.NEO || VoxyShaders.fits());
         take();
         if (use) {
            for (long key : want) {
               VoxyReal.Tile tile = (VoxyReal.Tile)TILES.get(key);
               if (tile == null) {
                  if (ASKED.size() < 64 && !ASKED.contains(key) && done.test(key)) {
                     ASKED.add(key);
                     ask(world, key, generation);
                  }
               } else {
                  tile.used = frame;
                  if (tile.open && (frame + key & 31L) == 0L && ASKED.size() < 64 && !ASKED.contains(key) && closed(key)) {
                     ASKED.add(key);
                     ask(world, key, generation);
                  }

                  if (SHOWN.size() < 320) {
                     SHOWN.add(tile);
                     int tx = (int)(key >> 32);
                     int tz = (int)key;
                     SHOWN_AT.add(new long[]{(long)tx, (long)tz});
                     double dx = Math.max(0.0, Math.abs((double)(tx * 32 + 16) - eye.x) - 16.0);
                     double dz = Math.max(0.0, Math.abs((double)(tz * 32 + 16) - eye.z) - 16.0);
                     if (dx * dx + dz * dz < own * own) {
                        NEAR.add(tile);
                     }
                  }
               }
            }
         }

         if (TILES.size() > 500 || !use && !TILES.isEmpty() && frame % 600L == 0L) {
            TILES.values().removeIf(t -> {
               if (frame - t.used < 600L && TILES.size() < 1000) {
                  return false;
               } else {
                  free(t);
                  return true;
               }
            });
         }

         upload();
         if (!SHOWN.isEmpty()) {
            VoxyReal.Sprites.move();
         }
      }
   }

   private static void free(VoxyReal.Tile t) {
      if (t.vao != 0) {
         GL30.glDeleteVertexArrays(t.vao);
         GL15.glDeleteBuffers(t.vbo);
      }
   }

   private static void take() {
      if (last != generation) {
         last = generation;
         TILES.values().forEach(VoxyReal::free);
         TILES.clear();
         ASKED.clear();
         if (pool != null) {
            pool.getQueue().clear();
         }
      }

      long until = System.nanoTime() + 3000000L;

      VoxyReal.Mesh mesh;
      while (System.nanoTime() < until && (mesh = READY.poll()) != null) {
         if (mesh.generation == generation) {
            ASKED.remove(mesh.key);
            VoxyReal.Tile tile = new VoxyReal.Tile();
            tile.solid = mesh.solid;
            tile.clear = mesh.clear;
            tile.used = frame;
            tile.open = mesh.open;
            if (mesh.data != null) {
               make(tile, mesh.data);
            }

            VoxyReal.Tile old = (VoxyReal.Tile)TILES.put(mesh.key, tile);
            if (old != null) {
               free(old);
            }
         }

         if (mesh.data != null) {
            MemoryUtil.memFree(mesh.data);
         }
      }
   }

   private static void make(VoxyReal.Tile tile, ByteBuffer data) {
      tile.vbo = GL45.glCreateBuffers();
      GL45.glNamedBufferStorage(tile.vbo, data, 0);
      int vao = tile.vao = GL45.glCreateVertexArrays();
      GL45.glVertexArrayVertexBuffer(vao, 0, tile.vbo, 0L, 28);
      int[][] parts = new int[][]{{3, 5126, 0, 0}, {4, 5121, 1, 12}, {2, 5126, 0, 16}, {2, 5123, 0, 24}};

      for (int i = 0; i < parts.length; i++) {
         GL45.glEnableVertexArrayAttrib(vao, i);
         GL45.glVertexArrayAttribFormat(vao, i, parts[i][0], parts[i][1], parts[i][2] == 1, parts[i][3]);
         GL45.glVertexArrayAttribBinding(vao, i, 0);
      }

      int quads = Math.max(tile.solid, tile.clear);
      if (quads > indexed) {
         indexed = Math.max(quads * 3 / 2, 65536);
         ByteBuffer list = MemoryUtil.memAlloc(indexed * 24);

         for (int q = 0; q < indexed; q++) {
            int v = q * 4;
            list.putInt(v).putInt(v + 1).putInt(v + 2).putInt(v + 2).putInt(v + 3).putInt(v);
         }

         list.flip();
         if (indices == 0) {
            indices = GL45.glCreateBuffers();
         }

         GL45.glNamedBufferData(indices, list, 35044);
         MemoryUtil.memFree(list);
      }

      GL45.glVertexArrayElementBuffer(vao, indices);
   }

   private static int wide;
   private static int tall;
   private static boolean resized;

   /** How many pixels are drawn. The shaders ask from which place a pixel of the sea is. */
   public static void size(int width, int height) {
      resized |= width != wide || height != tall;
      wide = width;
      tall = height;
   }

   /** How high the sea stands. The usual Voxy has it a little higher or lower at each level of detail: see VoxyShaders. */
   private static float sea;

   private static void upload() {
      boolean empty = SHOWN.isEmpty();
      float now = Minecraft.getInstance().level == null ? 0.0F : (float)Minecraft.getInstance().level.getSeaLevel() - 0.109375F;
      resized |= now != sea;
      sea = now;
      if (grid == 0) {
         grid = GL45.glCreateBuffers();
         GL45.glNamedBufferStorage(grid, 1056L, 256);
         gridEmpty = false;
      }

      if (!empty || !gridEmpty || resized) {
         resized = false;
         int[] out = new int[264];
         out[260] = Float.floatToIntBits(sea);
         out[2] = wide;
         out[3] = tall;
         if (!empty) {
            long[] first = SHOWN_AT.get(0);
            out[0] = (int)first[0] - 32;
            out[1] = (int)first[1] - 32;

            for (int i = SHOWN.size() - 1; i >= 0; i--) {
               int x = (int)SHOWN_AT.get(i)[0] - out[0];
               int z = (int)SHOWN_AT.get(i)[1] - out[1];
               if (x >= 0 && z >= 0 && x < 64 && z < 64) {
                  int bit = x + z * 64;
                  out[4 + (bit >> 5)] = out[4 + (bit >> 5)] | 1 << (bit & 31);
                  if (!NEAR.contains(SHOWN.get(i))) {
                     out[132 + (bit >> 5)] = out[132 + (bit >> 5)] | 1 << (bit & 31);
                  }
               } else {
                  SHOWN.remove(i);
                  SHOWN_AT.remove(i);
               }
            }
         }

         GL45.glNamedBufferSubData(grid, 0L, out);
         gridEmpty = empty;
      }

      GL30.glBindBufferBase(35345, 21, grid);
   }

   private static int shader(int type, String source) {
      int id = GL20.glCreateShader(type);
      GL20.glShaderSource(id, source);
      GL20.glCompileShader(id);
      if (GL20.glGetShaderi(id, 35713) == 0) {
         throw new IllegalStateException(GL20.glGetShaderInfoLog(id));
      } else {
         return id;
      }
   }
   private static int own;
   private static int ownColour;
   private static int ownDepth;
   private static int ownWide;
   private static int ownTall;
   private static int layer;
   private static int nothing;
   /** How far away something is, from its own depth. */
   private static final String AWAY = "float away(float depth, vec2 range) {\n    return range.x * range.y / (range.y - depth * (range.y - range.x));\n}\n";

   /**
    * Real blocks are drawn apart from the rest, with a depth of their own that spans no more than they do. In Voxy's a block 20,000 blocks away is
    * no farther than the one behind it: their faces came through each other.
    */
   private static void target(int width, int height) {
      if (own != 0 && ownWide == width && ownTall == height) {
         return;
      }

      if (own != 0) {
         GL30.glDeleteFramebuffers(own);
         GL11.glDeleteTextures(ownColour);
         GL11.glDeleteTextures(ownDepth);
      }

      own = GL45.glCreateFramebuffers();
      ownColour = GL45.glCreateTextures(3553);
      GL45.glTextureStorage2D(ownColour, 1, 32856, width, height);
      ownDepth = GL45.glCreateTextures(3553);
      GL45.glTextureStorage2D(ownDepth, 1, 36012, width, height);
      for (int t : new int[]{ownColour, ownDepth}) {
         GL45.glTextureParameteri(t, 10241, 9728);
         GL45.glTextureParameteri(t, 10240, 9728);
      }

      GL45.glNamedFramebufferTexture(own, 36064, ownColour, 0);
      GL45.glNamedFramebufferTexture(own, 36096, ownDepth, 0);
      if (GL45.glCheckNamedFramebufferStatus(own, 36160) != 36053) {
         throw new IllegalStateException("no picture for real blocks");
      }

      ownWide = width;
      ownTall = height;
   }

   /** The nearest and the farthest that is drawn. */
   private static float[] range(Viewport<?> view) {
      double near = Double.MAX_VALUE;
      double far = 0.0;
      double high = Math.max(Math.abs(view.cameraY - 1024.0), Math.abs(view.cameraY + 128.0));

      for (long[] at : SHOWN_AT) {
         double dx = Math.abs((double)at[0] * 32.0 + 16.0 - view.cameraX);
         double dz = Math.abs((double)at[1] * 32.0 + 16.0 - view.cameraZ);
         // (straight ahead is less far than on the way there: half of it at the edge of the widest view)
         near = Math.min(near, Math.hypot(Math.max(0.0, dx - 16.0), Math.max(0.0, dz - 16.0)));
         far = Math.max(far, Math.hypot(Math.hypot(dx + 16.0, dz + 16.0), high));
      }

      return new float[]{(float)Math.max(4.0, near * 0.5), (float)(far + 64.0)};
   }

   private static void lay(Viewport<?> view, float[] range, int[] port, boolean zeroToOne) {
      if (layer == 0) {
         int id = GL20.glCreateProgram();
         GL20.glAttachShader(id, shader(35633, "#version 450 core\nvoid main() {\n    gl_Position = vec4(vec2(gl_VertexID & 1, gl_VertexID >> 1) * 4.0 - 1.0, 0.0, 1.0);\n}\n"));
         GL20.glAttachShader(id, shader(35632, "#version 450 core\nlayout(binding = 0) uniform sampler2D colours;\nlayout(binding = 2) uniform sampler2D own;\nlayout(location = 4) uniform vec4 range;\nlayout(location = 5) uniform vec2 corner;\nlayout(location = 6) uniform vec3 depth;\nlayout(location = 0) out vec4 colour;\n" + AWAY + """
            void main() {
                ivec2 at = ivec2(gl_FragCoord.xy - corner);
                float d = texelFetch(own, at, 0).r;
                if (d >= 1.0) discard;
                colour = texelFetch(colours, at, 0);
                // the depth it has among all else
                float w = away(d, range.xy);
                float z = depth.y / w - depth.x;
                gl_FragDepth = clamp(depth.z > 0.0 ? z : z * 0.5 + 0.5, 0.0, 1.0);
            }
            """));
         GL20.glLinkProgram(id);
         if (GL20.glGetProgrami(id, 35714) == 0) {
            throw new IllegalStateException(GL20.glGetProgramInfoLog(id));
         }

         layer = id;
         nothing = GL45.glCreateVertexArrays();
      }

      GL20.glUseProgram(layer);
      GL30.glBindVertexArray(nothing);
      GL45.glBindTextureUnit(0, ownColour);
      GL45.glBindTextureUnit(2, ownDepth);
      GL33.glBindSampler(2, 0);
      GL11.glDepthFunc(reverse ? 518 : 515);
      GL20.glUniform4f(4, range[0], range[1], 1.0F, 0.0F);
      GL20.glUniform2f(5, (float)port[0], (float)port[1]);
      Matrix4f p = new Matrix4f(view.projection);
      GL20.glUniform3f(6, p.m22(), p.m32(), zeroToOne ? 1.0F : 0.0F);
      GL11.glDrawArrays(4, 0, 3);
   }

   public static void draw(Viewport<?> view, boolean clear) {
      if (ON && !SHOWN.isEmpty() && !broken) {
         int oldProgram = GL11.glGetInteger(35725);
         int oldVao = GL11.glGetInteger(34229);
         int oldUnit = GL11.glGetInteger(34016);
         boolean oldBlend = GL11.glIsEnabled(3042);
         boolean oldCull = GL11.glIsEnabled(2884);
         boolean oldMask = GL11.glGetBoolean(2930);
         boolean oldTest = GL11.glIsEnabled(2929);
         int oldFunc = GL11.glGetInteger(2932);
         int[] blend = new int[]{GL11.glGetInteger(32969), GL11.glGetInteger(32968), GL11.glGetInteger(32971), GL11.glGetInteger(32970)};
         int[] textures = new int[3];
         int[] samplers = new int[3];
         int drawn = GL11.glGetInteger(36006);
         int read = GL11.glGetInteger(36010);
         int[] port = new int[4];
         GL11.glGetIntegerv(2978, port);
         boolean oldOffset = GL11.glIsEnabled(32823);
         float[] offsets = {GL11.glGetFloat(32824), GL11.glGetFloat(10752)};

         for (int i = 0; i < 3; i++) {
            GL13.glActiveTexture(33984 + i);
            textures[i] = GL11.glGetInteger(32873);
            samplers[i] = GL11.glGetInteger(35097);
         }

         boolean var24 = false;

         label193: {
            try {
               var24 = true;
               if (program == 0) {
                  int id = GL20.glCreateProgram();
                  GL20.glAttachShader(
                     id,
                     shader(
                        35633,
                        "#version 450 core\nlayout(location = 0) in vec3 pos;\nlayout(location = 1) in vec4 colour;\nlayout(location = 2) in vec2 tex;\nlayout(location = 3) in vec2 light;\nlayout(location = 0) uniform mat4 view;\nlayout(location = 1) uniform vec3 from;\nlayout(location = 3) uniform vec3 part;\nlayout(location = 2) uniform vec3 curve;\n// nearest, farthest, whether this has its own depth, whether depth goes from 0 to 1 in clip space\nlayout(location = 4) uniform vec4 range;\nlayout(location = 0) out vec4 tint;\nlayout(location = 1) out vec2 uv;\nlayout(location = 2) out flat int kind;\nlayout(binding = 1) uniform sampler2D lights;\n%s\nvoid main() {\n    vec2 l = vec2(mod(light.x, 256.0), mod(light.y, 256.0));\n    kind = int(light.y) / 256;\n    tint = vec4(colour.rgb * textureLod(lights, clamp((l + %l) / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)), 0.0).rgb, colour.a);\n    uv = tex;\n    gl_Position = view * vec4(farlandBend((from + pos) - part, vec2(0), curve.xy, curve.z), 1.0);\n    if (range.z > 0.0) {\n        float w = gl_Position.w;\n        gl_Position.z = range.w > 0.0 ? range.y * (w - range.x) / (range.y - range.x) : ((range.y + range.x) * w - 2.0 * range.y * range.x) / (range.y - range.x);\n    }\n}\n"
                           // the usual Voxy asks for the middle of a step of light, the game and Neo-Voxy for the edge between two of them, that is
                           // darker by an eighth: what is drawn here must not stand out from what Voxy draws around it
                           .replace("%l", Voxys.NEO ? "0.0" : "8.0")
                           .replace(
                              "%s",
                              "vec3 farlandBend(vec3 p, vec2 eye, vec2 curve, float base) {\n    vec2 away = p.xz - eye;\n    float dist = length(away);\n    float beyond = dist - curve.y;\n    if (curve.x <= 0.0 || beyond <= 0.0) return p;\n    float r = max(curve.x + p.y + base, 1.0);\n    float turn = beyond / r;\n    p.y += (cos(turn) - 1.0) * r;\n    p.xz = eye + away * ((curve.y + sin(turn) * r) / dist);\n    return p;\n}\n"
                           )
                     )
                  );
                  GL20.glAttachShader(
                     id,
                     shader(
                        35632,
                        "#version 450 core\nlayout(location = 0) in vec4 tint;\nlayout(location = 1) in vec2 uv;\nlayout(location = 2) in flat int kind;\nlayout(binding = 0) uniform sampler2D blocks;\nlayout(binding = 2) uniform sampler2D own;\nlayout(location = 4) uniform vec4 range;\nlayout(location = 5) uniform vec2 corner;\nlayout(location = 0) out vec4 colour;\n" + AWAY + "void main() {\n    if (range.z <= 0.0) {\n        float there = texelFetch(own, ivec2(gl_FragCoord.xy - corner), 0).r;\n        if (there < 1.0 && 1.0 / gl_FragCoord.w > away(there, range.xy) * 1.000002 + 0.01) discard;\n    }\n    vec4 c = kind == 2 ? textureLod(blocks, uv, 0.0) : texture(blocks, uv);\n    if (kind == 1 && c.a < 0.5 || kind == 2 && c.a < 0.1) discard;\n    // the lowest bits tell Voxy that this has its shadows already\n    colour = kind == 3 ? c * tint : vec4(c.rgb * tint.rgb, 1.0 / 255.0);\n}\n"
                     )
                  );
                  GL20.glLinkProgram(id);
                  if (GL20.glGetProgrami(id, 35714) == 0) {
                     throw new IllegalStateException(GL20.glGetProgramInfoLog(id));
                  }

                  program = id;
               }

               Minecraft mc = Minecraft.getInstance();
               GL20.glUseProgram(program);
               GL45.glBindTextureUnit(0, mc.getTextureManager().getTexture(TextureAtlas.LOCATION_BLOCKS).getId());
               GL45.glBindTextureUnit(1, mc.getTextureManager().getTexture(ResourceLocation.withDefaultNamespace("dynamic/light_map_1")).getId());
               GL33.glBindSampler(0, 0);
               GL33.glBindSampler(1, 0);
               GL11.glEnable(2929);
               GL11.glDepthFunc(reverse ? 518 : 515);
               GL11.glDepthMask(true);
               GL11.glEnable(2884);
               if (clear) {
                  GL11.glEnable(3042);
                  GL14.glBlendFuncSeparate(770, 771, 1, 771);
               } else {
                  GL11.glDisable(3042);
               }

               float[] range = range(view);
               boolean zeroToOne = GL11.glGetInteger(37725) == 37727;
               if (!clear) {
                  target(port[2], port[3]);
                  GL30.glBindFramebuffer(36160, own);
                  GL11.glViewport(0, 0, port[2], port[3]);
                  GL45.glClearNamedFramebufferfv(own, 6144, 0, new float[4]);
                  GL45.glClearNamedFramebufferfv(own, 6145, 0, new float[]{1.0F});
                  GL11.glDepthFunc(515);
               } else {
                  // (Voxy's depth is coarse out there: water a little above its ground must not vanish in it)
                  GL45.glBindTextureUnit(2, ownDepth);
                  GL33.glBindSampler(2, 0);
                  GL11.glEnable(32823);
                  GL11.glPolygonOffset(0.0F, reverse ? 4.0F : -4.0F);
               }

               GL20.glUniform4f(4, range[0], range[1], clear ? 0.0F : 1.0F, zeroToOne ? 1.0F : 0.0F);
               GL20.glUniform2f(5, (float)port[0], (float)port[1]);
               float[] matrix = new Matrix4f(view.projection).mul(view.modelView).get(new float[16]);
               GL20.glUniformMatrix4fv(0, false, matrix);
               GL20.glUniform3f(2, VoxyCurve.radius(), VoxyCurve.start(), (float)(view.cameraY - Math.floor(view.cameraY / 32.0) * 32.0));
               GL20.glUniform3f(
                  3,
                  (float)(view.cameraX - Math.floor(view.cameraX)),
                  (float)(view.cameraY - Math.floor(view.cameraY)),
                  (float)(view.cameraZ - Math.floor(view.cameraZ))
               );

               for (int n = 0; n < SHOWN.size(); n++) {
                  int i = clear ? SHOWN.size() - 1 - n : n;
                  VoxyReal.Tile tile = SHOWN.get(i);
                  int quads = clear ? tile.clear : tile.solid;
                  if (quads != 0 && (!clear || !NEAR.contains(tile))) {
                     long[] at = SHOWN_AT.get(i);
                     GL20.glUniform3f(
                        1,
                        (float)((double)at[0] * 32.0 - Math.floor(view.cameraX)),
                        (float)(-Math.floor(view.cameraY)),
                        (float)((double)at[1] * 32.0 - Math.floor(view.cameraZ))
                     );
                     GL30.glBindVertexArray(tile.vao);
                     if (clear) {
                        GL32.glDrawElementsBaseVertex(4, quads * 6, 5125, 0L, tile.solid * 4);
                     } else {
                        GL11.glDrawElements(4, quads * 6, 5125, 0L);
                     }
                  }
               }

               if (!clear) {
                  GL30.glBindFramebuffer(36009, drawn);
                  GL30.glBindFramebuffer(36008, read);
                  GL11.glViewport(port[0], port[1], port[2], port[3]);
                  lay(view, range, port, zeroToOne);
               }

               var24 = false;
               break label193;
            } catch (RuntimeException var25) {
               broken = true;
               Farland.LOG.error("[farland] Drawing real blocks far away failed: they stay as Voxy draws them", var25);
               var24 = false;
            } finally {
               if (var24) {
                  GL30.glBindFramebuffer(36009, drawn);
                  GL30.glBindFramebuffer(36008, read);
                  GL11.glViewport(port[0], port[1], port[2], port[3]);
                  set(32823, oldOffset);
                  GL11.glPolygonOffset(offsets[0], offsets[1]);
                  GL20.glUseProgram(oldProgram);
                  GL30.glBindVertexArray(oldVao);

                  for (int i = 0; i < 3; i++) {
                     GL45.glBindTextureUnit(i, textures[i]);
                     GL33.glBindSampler(i, samplers[i]);
                  }

                  GL13.glActiveTexture(oldUnit);
                  set(3042, oldBlend);
                  set(2884, oldCull);
                  set(2929, oldTest);
                  GL11.glDepthMask(oldMask);
                  GL11.glDepthFunc(oldFunc);
                  GL14.glBlendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
               }
            }

            GL30.glBindFramebuffer(36009, drawn);
            GL30.glBindFramebuffer(36008, read);
            GL11.glViewport(port[0], port[1], port[2], port[3]);
            set(32823, oldOffset);
            GL11.glPolygonOffset(offsets[0], offsets[1]);
            GL20.glUseProgram(oldProgram);
            GL30.glBindVertexArray(oldVao);

            for (int i = 0; i < 3; i++) {
               GL45.glBindTextureUnit(i, textures[i]);
               GL33.glBindSampler(i, samplers[i]);
            }

            GL13.glActiveTexture(oldUnit);
            set(3042, oldBlend);
            set(2884, oldCull);
            set(2929, oldTest);
            GL11.glDepthMask(oldMask);
            GL11.glDepthFunc(oldFunc);
            GL14.glBlendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
            return;
         }

         GL30.glBindFramebuffer(36009, drawn);
         GL30.glBindFramebuffer(36008, read);
         GL11.glViewport(port[0], port[1], port[2], port[3]);
         set(32823, oldOffset);
         GL11.glPolygonOffset(offsets[0], offsets[1]);
         GL20.glUseProgram(oldProgram);
         GL30.glBindVertexArray(oldVao);

         for (int i = 0; i < 3; i++) {
            GL45.glBindTextureUnit(i, textures[i]);
            GL33.glBindSampler(i, samplers[i]);
         }

         GL13.glActiveTexture(oldUnit);
         set(3042, oldBlend);
         set(2884, oldCull);
         set(2929, oldTest);
         GL11.glDepthMask(oldMask);
         GL11.glDepthFunc(oldFunc);
         GL14.glBlendFuncSeparate(blend[0], blend[1], blend[2], blend[3]);
      }
   }

   private static void set(int what, boolean on) {
      if (on) {
         GL11.glEnable(what);
      } else {
         GL11.glDisable(what);
      }
   }

   private static void ask(WorldEngine world, long key, int made) {
      if (pool == null) {
         int n = Math.clamp((long)(Runtime.getRuntime().availableProcessors() / 4), 1, 4);
         pool = new ThreadPoolExecutor(n, n, 10L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
            Thread t = new Thread(r, "farland-real");
            t.setDaemon(true);
            t.setPriority(4);
            return t;
         });
         pool.allowCoreThreadTimeOut(true);
      }

      ClientLevel level = Minecraft.getInstance().level;
      pool.execute(() -> {
         if (made == generation && level != null) {
            boolean open = !closed(key);

            VoxyReal.Mesh mesh;
            try {
               mesh = new VoxyReal.Maker(world, level, (int)(key >> 32), (int)key).make(key, made, open);
            } catch (Throwable var8) {
               if (!complained) {
                  complained = true;
                  Farland.LOG.error("[farland] Could not build the blocks of a far tile", var8);
               }

               mesh = new VoxyReal.Mesh(key, made, null, 0, 0, false);
            }

            READY.add(mesh);
         }
      });
   }

   private static final class Maker implements BlockAndTintGetter {
      private static final Map<BlockState, Boolean> FULL = Collections.synchronizedMap(new IdentityHashMap<>());
      private final Mapper mapper;
      private final WorldEngine world;
      private final ClientLevel level;
      private final int tx;
      private final int tz;
      private final int low;
      private final int high;
      private final long[][] sections;
      private final boolean[] looked;
      private final int sea;
      private final Map<ColorResolver, int[]> tints = new IdentityHashMap<>();
      private BlockState[] states = new BlockState[1024];
      private boolean[] full = new boolean[1024];
      private Biome[] biomes = new Biome[256];
      private final int[] tops = new int[2304];

      Maker(WorldEngine world, ClientLevel level, int tx, int tz) {
         this.world = world;
         this.mapper = world.getMapper();
         this.level = level;
         this.tx = tx;
         this.tz = tz;
         this.low = Math.floorDiv(level.getMinBuildHeight(), 32);
         this.high = Math.floorDiv(level.getMaxBuildHeight() - 1, 32);
         this.sections = new long[9 * (this.high - this.low + 1)][];
         this.looked = new boolean[this.sections.length];
         this.sea = level.getSeaLevel();
      }

      @Nullable
      private long[] section(int sx, int sy, int sz) {
         if (sy >= this.low && sy <= this.high && sx >= -1 && sx <= 1 && sz >= -1 && sz <= 1) {
            int at = (sy - this.low) * 9 + (sz + 1) * 3 + sx + 1;
            if (!this.looked[at]) {
               this.looked[at] = true;
               WorldSection s = this.world.acquireIfExists(0, this.tx + sx, sy, this.tz + sz);
               if (s != null) {
                  this.sections[at] = (long[])Voxys.blocks(s).clone();
                  s.release();
               }
            }

            return this.sections[at];
         } else {
            return null;
         }
      }

      private long id(int x, int y, int z) {
         long[] s = this.section(x >> 5, y >> 5, z >> 5);
         if (s != null) {
            long id = s[(y & 31) << 10 | (z & 31) << 5 | x & 31];
            if (Mapper.isAir(id) && (x >> 5 | z >> 5) != 0 && this.goesOn(y)) {
               long own = this.id(Math.clamp((long)x, 0, 31), y, Math.clamp((long)z, 0, 31));
               if (!Mapper.isAir(own)
                  && (y < this.sea && !this.state(own).getFluidState().isEmpty() || this.state(own).getBlock() instanceof HalfTransparentBlock)) {
                  return own;
               }
            }

            return id;
         } else {
            if ((x >> 5 | z >> 5) != 0) {
               int ix = Math.clamp((long)x, 0, 31);
               int iz = Math.clamp((long)z, 0, 31);
               if (this.section(0, y >> 5, 0) != null) {
                  long own = this.id(ix, y, iz);
                  if (!Mapper.isAir(own) && (!this.state(own).getFluidState().isEmpty() || this.state(own).getBlock() instanceof HalfTransparentBlock)) {
                     return own;
                  }
               }

               if (this.section(0, y + 6 >> 5, 0) != null) {
                  long own = this.id(ix, y + 6, iz);
                  if (!Mapper.isAir(own) && this.isFull(own)) {
                     return own;
                  }
               }
            }

            return Mapper.airWithLight(15);
         }
      }

      private boolean goesOn(int y) {
         return y <= this.sea;
      }

      private BlockState state(long id) {
         if (Mapper.isAir(id)) {
            return Blocks.AIR.defaultBlockState();
         } else {
            int b = Mapper.getBlockId(id);
            if (b >= this.states.length) {
               this.states = Arrays.copyOf(this.states, b * 2);
               this.full = Arrays.copyOf(this.full, b * 2);
            }

            BlockState s = this.states[b];
            if (s == null) {
               s = this.states[b] = this.mapper.getBlockStateFromBlockId(b);
               this.full[b] = FULL.computeIfAbsent(s, k -> k.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
            }

            return s;
         }
      }

      private boolean isFull(long id) {
         this.state(id);
         return !Mapper.isAir(id) && this.full[Mapper.getBlockId(id)];
      }

      private Biome biome(int id) {
         if (id >= this.biomes.length) {
            this.biomes = Arrays.copyOf(this.biomes, id * 2);
         }

         Biome b = this.biomes[id];
         if (b == null) {
            Registry<Biome> all = this.level.registryAccess().registryOrThrow(Registries.BIOME);
            BiomeEntry[] entries = Voxys.biomes(this.mapper);
            BiomeEntry entry = id < entries.length ? entries[id] : null;
            b = entry == null ? null : (Biome)all.get(ResourceLocation.tryParse(entry.biome));
            if (b == null) {
               b = (Biome)all.getOrThrow(Biomes.PLAINS);
            }

            this.biomes[id] = b;
         }

         return b;
      }

      public BlockState getBlockState(BlockPos p) {
         return this.state(this.id(p.getX() - this.tx * 32, p.getY(), p.getZ() - this.tz * 32));
      }

      public FluidState getFluidState(BlockPos p) {
         return this.getBlockState(p).getFluidState();
      }

      @Nullable
      public BlockEntity getBlockEntity(BlockPos p) {
         return null;
      }

      public float getShade(Direction side, boolean shade) {
         return this.level.getShade(side, shade);
      }

      public LevelLightEngine getLightEngine() {
         return this.level.getLightEngine();
      }

      private int light(BlockPos p) {
         return Mapper.getLightId(this.id(p.getX() - this.tx * 32, p.getY(), p.getZ() - this.tz * 32));
      }

      public int getBrightness(LightLayer layer, BlockPos p) {
         int l = this.light(p);
         return layer == LightLayer.SKY ? l & 15 : l >> 4 & 15;
      }

      public int getRawBrightness(BlockPos p, int dark) {
         int l = this.light(p);
         return Math.max((l & 15) - dark, l >> 4 & 15);
      }

      public int getBlockTint(BlockPos p, ColorResolver colour) {
         int x = Math.clamp((long)(p.getX() - this.tx * 32), -1, 32);
         int z = Math.clamp((long)(p.getZ() - this.tz * 32), -1, 32);
         int[] known = this.tints.computeIfAbsent(colour, cx -> new int[1156]);
         int at = x + 1 + (z + 1) * 34;
         if (known[at] == 0) {
            int r = Math.min(7, (Integer)Minecraft.getInstance().options.biomeBlendRadius().get());
            int red = 0;
            int green = 0;
            int blue = 0;
            int n = 0;

            for (int dz = -r; dz <= r; dz++) {
               for (int dx = -r; dx <= r; dx++) {
                  int id = this.top(x + dx, z + dz);
                  int c = colour.getColor(this.biome(id), (double)(this.tx * 32 + x + dx), (double)(this.tz * 32 + z + dz));
                  red += c >> 16 & 0xFF;
                  green += c >> 8 & 0xFF;
                  blue += c & 0xFF;
                  n++;
               }
            }

            known[at] = 0xFF000000 | red / n << 16 | green / n << 8 | blue / n;
         }

         return known[at] & 16777215;
      }

      private int top(int x, int z) {
         int at = x + 8 + (z + 8) * 48;
         if (this.tops[at] == 0) {
            int found = -1;

            for (int sy = this.high; sy >= this.low && found < 0; sy--) {
               long[] s = this.section(x >> 5, sy, z >> 5);

               for (int y = 31; s != null && y >= 0; y--) {
                  long id = s[y << 10 | (z & 31) << 5 | x & 31];
                  if (!Mapper.isAir(id)) {
                     found = Mapper.getBiomeId(id);
                     break;
                  }
               }
            }

            if (found < 0 && (x >> 5 | z >> 5) != 0) {
               found = this.top(Math.clamp((long)x, 0, 31), Math.clamp((long)z, 0, 31));
            }

            this.tops[at] = Math.max(found, 0) + 1;
         }

         return this.tops[at] - 1;
      }

      public int getHeight() {
         return this.level.getHeight();
      }

      public int getMinBuildHeight() {
         return this.level.getMinBuildHeight();
      }

      VoxyReal.Mesh make(long key, int made, boolean open) {
         BlockRenderDispatcher blocks = Minecraft.getInstance().getBlockRenderer();
         VoxyReal.Out solid = new VoxyReal.Out();
         VoxyReal.Out clear = new VoxyReal.Out();

         VoxyReal.Mesh var31;
         try {
            RandomSource random = RandomSource.create();
            PoseStack pose = new PoseStack();
            MutableBlockPos pos = new MutableBlockPos();

            for (int sy = this.low; sy <= this.high; sy++) {
               long[] s = this.section(0, sy, 0);
               if (s != null) {
                  for (int i = 0; i < s.length; i++) {
                     long id = s[i];
                     if (!Mapper.isAir(id)) {
                        int x = i & 31;
                        int z = i >> 5 & 31;
                        int y = sy * 32 + (i >> 10);
                        if (!this.isFull(this.id(x, y + 1, z))
                           || !this.isFull(this.id(x - 1, y, z))
                           || !this.isFull(this.id(x + 1, y, z))
                           || !this.isFull(this.id(x, y, z - 1))
                           || !this.isFull(this.id(x, y, z + 1))
                           || !this.isFull(this.id(x, y - 1, z))) {
                           BlockState state = this.state(id);
                           pos.set(this.tx * 32 + x, y, this.tz * 32 + z);
                           FluidState fluid = state.getFluidState();
                           if (!fluid.isEmpty()) {
                              boolean through = ItemBlockRenderTypes.getRenderLayer(fluid) == RenderType.translucent();
                              VoxyReal.Out out = through ? clear : solid;
                              out.kind = through ? 3 : 0;
                              out.dx = (float)(x & 16);
                              out.dy = (float)(y & -16);
                              out.dz = (float)(z & 16);
                              int from = out.count;
                              blocks.renderLiquid(pos, this, out, state, fluid);
                              out.inside(from);
                              out.dx = out.dy = out.dz = 0.0F;
                           }

                           if (state.getRenderShape() == RenderShape.MODEL) {
                              pose.pushPose();
                              pose.translate((float)x, (float)y, (float)z);
                              farland.Loader.draw(blocks, state, pos, this, pose, random, type -> {
                                 boolean through = type == RenderType.translucent() || type == RenderType.tripwire();
                                 VoxyReal.Out out = through ? clear : solid;
                                 out.kind = through ? 3 : (type == RenderType.cutoutMipped() ? 1 : (type == RenderType.cutout() ? 2 : 0));
                                 return out;
                              });
                              pose.popPose();
                           }
                        }
                     }
                  }
               }
            }

            int count = solid.count + clear.count;
            if (count != 0) {
               ByteBuffer all = MemoryUtil.memAlloc(count * 28);
               MemoryUtil.memCopy(MemoryUtil.memAddress(solid.data), MemoryUtil.memAddress(all), (long)solid.count * 28L);
               MemoryUtil.memCopy(MemoryUtil.memAddress(clear.data), MemoryUtil.memAddress(all) + (long)solid.count * 28L, (long)clear.count * 28L);
               return new VoxyReal.Mesh(key, made, all, solid.count / 4, clear.count / 4, open);
            }

            var31 = new VoxyReal.Mesh(key, made, null, 0, 0, open);
         } finally {
            MemoryUtil.memFree(solid.data);
            MemoryUtil.memFree(clear.data);
         }

         return var31;
      }
   }

   private static record Mesh(long key, int generation, @Nullable ByteBuffer data, int solid, int clear, boolean open) {
   }

   private static final class Out implements VertexConsumer {
      ByteBuffer data = MemoryUtil.memAlloc(262144);
      int count;
      int kind;
      float dx;
      float dy;
      float dz;

      public VertexConsumer addVertex(float x, float y, float z) {
         if (this.data.capacity() < (this.count + 1) * 28) {
            this.data = MemoryUtil.memRealloc(this.data, this.data.capacity() * 2);
         }

         int at = this.count++ * 28;
         this.data.putFloat(at, x + this.dx).putFloat(at + 4, y + this.dy).putFloat(at + 8, z + this.dz).putInt(at + 12, -1);
         return this;
      }

      private int at() {
         return (this.count - 1) * 28;
      }

      /**
       * Keeps the pictures of these faces off their edges. Far away a pixel right between two blocks can lie a little outside of both, and what
       * is next to water among the pictures is dark: a line across the sea.
       */
      void inside(int from) {
         for (int v = from; v + 4 <= this.count; v += 4) {
            for (int part = 16; part <= 20; part += 4) {
               float middle = 0.0F;

               for (int i = 0; i < 4; i++) {
                  middle += this.data.getFloat((v + i) * 28 + part) * 0.25F;
               }

               for (int i = 0; i < 4; i++) {
                  int at = (v + i) * 28 + part;
                  this.data.putFloat(at, middle + (this.data.getFloat(at) - middle) * 0.94F);
               }
            }
         }
      }

      public VertexConsumer setColor(int r, int g, int b, int a) {
         int at = this.at() + 12;
         this.data.put(at, (byte)r).put(at + 1, (byte)g).put(at + 2, (byte)b).put(at + 3, (byte)a);
         return this;
      }

      public VertexConsumer setUv(float u, float v) {
         this.data.putFloat(this.at() + 16, u).putFloat(this.at() + 20, v);
         return this;
      }

      public VertexConsumer setUv1(int u, int v) {
         return this;
      }

      public VertexConsumer setUv2(int u, int v) {
         this.data.putShort(this.at() + 24, (short)(u & 0xFF)).putShort(this.at() + 26, (short)(v & 0xFF | this.kind << 8));
         return this;
      }

      public VertexConsumer setNormal(float x, float y, float z) {
         return this;
      }
   }

   private static final class Sprites {
      private static List<TextureAtlasSprite> moving;
      private static Object util;
      private static Method mark;
      private static TextureAtlas of;

      static void move() {
         try {
            TextureAtlas atlas = Minecraft.getInstance().getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
            if (moving == null || of != atlas || VoxyReal.frame % 1200L == 0L) {
               Class<?> c = Class.forName("net.caffeinemc.mods.sodium.api.texture.SpriteUtil");
               util = c.getField("INSTANCE").get(null);
               mark = c.getMethod("markSpriteActive", TextureAtlasSprite.class);
               Method has = c.getMethod("hasAnimation", TextureAtlasSprite.class);
               List<TextureAtlasSprite> list = new ArrayList<>();

               for (TextureAtlasSprite s : farland.Loader.sprites(atlas)) {
                  if ((Boolean)has.invoke(util, s)) {
                     list.add(s);
                  }
               }

               moving = list;
               of = atlas;
            }

            for (TextureAtlasSprite sx : moving) {
               mark.invoke(util, sx);
            }
         } catch (LinkageError | ReflectiveOperationException var6) {
            moving = List.of();
         }
      }
   }

   private static final class Tile {
      int vao;
      int vbo;
      int solid;
      int clear;
      long used;
      boolean open;
   }
}
