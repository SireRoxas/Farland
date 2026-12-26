package farland.voxy;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import farland.Farland;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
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
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL31;
import org.lwjgl.opengl.GL33;
import org.lwjgl.opengl.GL45;
import org.lwjgl.system.MemoryUtil;

/**
 * What is zoomed in on so far that single blocks are to be made out is drawn as the game draws blocks near the player:
 * their own models, plants, snow layers, water that moves. Voxy leaves out its own boxes there.
 */
public final class VoxyReal {
	private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.real", "true"));
	private static boolean on = true;
	/** Pixels a block has to have. */
	static final double PIXELS = 3.5;
	static final int MOST = 320;
	private static final int KEPT = 500;
	private static final int STRIDE = 28;
	public static final int BINDING = 21;
	private static final int GRID = 64;

	private record Mesh(long key, int generation, @Nullable ByteBuffer data, int solid, int clear, boolean open) {
	}

	private static final class Tile {
		int vao;
		int vbo;
		int solid;
		int clear;
		long used;
		/** Made while a tile beside it was still missing. */
		boolean open;
	}

	private static boolean closed(long key) {
		int x = (int) (key >> 32);
		int z = (int) key;
		return done.test(key(x - 1, z)) && done.test(key(x + 1, z)) && done.test(key(x, z - 1)) && done.test(key(x, z + 1));
	}

	private static volatile WorldEngine engine;
	private static volatile LongPredicate done = k -> false;
	private static volatile long[] wanted = new long[0];
	private static volatile int generation;
	private static final Long2ObjectOpenHashMap<Tile> TILES = new Long2ObjectOpenHashMap<>();
	private static final LongOpenHashSet ASKED = new LongOpenHashSet();
	private static final ConcurrentLinkedQueue<Mesh> READY = new ConcurrentLinkedQueue<>();
	private static final List<Tile> SHOWN = new ArrayList<>();
	private static final List<long[]> SHOWN_AT = new ArrayList<>();
	/** Those that reach into the land the game draws itself: twice water is too bright, there Voxy draws it and stops where the game begins. */
	private static final java.util.Set<Tile> NEAR = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
	private static ThreadPoolExecutor pool;
	private static long frame;
	private static int program;
	private static int grid;
	private static int indices;
	private static int indexed;
	private static boolean gridEmpty;
	private static boolean broken;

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

	/** Whether this tile has its real blocks, not only what a coarser one filled in. */
	static boolean drawn(int x, int z) {
		return done.test(key(x, z));
	}

	private static volatile byte[] waters = new byte[0];

	static boolean water(int block) {
		byte[] known = waters;
		if (block >= known.length || known[block] == 0) {
			WorldEngine world = engine;
			if (world == null) {
				return false;
			}
			byte is = (byte) (world.getMapper().getBlockStateFromBlockId(block).is(Blocks.WATER) ? 2 : 1);
			synchronized (VoxyReal.class) {
				known = waters.length > block ? waters.clone() : java.util.Arrays.copyOf(waters, block * 2 + 64);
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
		return (long) x << 32 | z & 0xFFFFFFFFL;
	}

	// ---- drawing

	/** Before Voxy draws: which tiles are ready, so that it leaves them out. */
	public static void begin(AbstractRenderPipeline pipeline) {
		if (!ON) {
			return;
		}
		on = true;
		frame++;
		SHOWN.clear();
		SHOWN_AT.clear();
		NEAR.clear();
		var eye = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
		double own = Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0 + 32.0;
		WorldEngine world = engine;
		long[] want = wanted;
		boolean use = on && !broken && world != null && want.length > 0 && pipeline instanceof NormalRenderPipeline;
		take();
		if (use) {
			for (long key : want) {
				Tile tile = TILES.get(key);
				if (tile == null) {
					if (ASKED.size() < 64 && !ASKED.contains(key) && done.test(key)) {
						ASKED.add(key);
						ask(world, key, generation);
					}
					continue;
				}
				tile.used = frame;
				if (tile.open && (frame + key & 31L) == 0L && ASKED.size() < 64 && !ASKED.contains(key) && closed(key)) {
					// shown as it is until the better one is there
					ASKED.add(key);
					ask(world, key, generation);
				}
				if (SHOWN.size() < MOST) {
					SHOWN.add(tile);
					int tx = (int) (key >> 32);
					int tz = (int) key;
					SHOWN_AT.add(new long[]{tx, tz});
					double dx = Math.max(0.0, Math.abs(tx * 32 + 16 - eye.x) - 16.0);
					double dz = Math.max(0.0, Math.abs(tz * 32 + 16 - eye.z) - 16.0);
					if (dx * dx + dz * dz < own * own) {
						NEAR.add(tile);
					}
				}
			}
		}
		if (TILES.size() > KEPT || !use && !TILES.isEmpty() && frame % 600 == 0) {
			TILES.values().removeIf(t -> {
				if (frame - t.used < 600 && TILES.size() < KEPT * 2) {
					return false;
				}
				free(t);
				return true;
			});
		}
		upload();
		if (!SHOWN.isEmpty()) {
			Sprites.move();
		}
	}

	private static void free(Tile t) {
		if (t.vao != 0) {
			GL30.glDeleteVertexArrays(t.vao);
			GL15.glDeleteBuffers(t.vbo);
		}
	}

	private static int last = -1;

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
		long until = System.nanoTime() + 3_000_000L;
		Mesh mesh;
		while (System.nanoTime() < until && (mesh = READY.poll()) != null) {
			if (mesh.generation == generation) {
				ASKED.remove(mesh.key);
				Tile tile = new Tile();
				tile.solid = mesh.solid;
				tile.clear = mesh.clear;
				tile.used = frame;
				tile.open = mesh.open;
				if (mesh.data != null) {
					make(tile, mesh.data);
				}
				Tile old = TILES.put(mesh.key, tile);
				if (old != null) {
					free(old);
				}
			}
			if (mesh.data != null) {
				MemoryUtil.memFree(mesh.data);
			}
		}
	}

	private static void make(Tile tile, ByteBuffer data) {
		tile.vbo = GL45.glCreateBuffers();
		GL45.glNamedBufferStorage(tile.vbo, data, 0);
		int vao = tile.vao = GL45.glCreateVertexArrays();
		GL45.glVertexArrayVertexBuffer(vao, 0, tile.vbo, 0L, STRIDE);
		int[][] parts = {{3, GL11.GL_FLOAT, 0, 0}, {4, GL11.GL_UNSIGNED_BYTE, 1, 12}, {2, GL11.GL_FLOAT, 0, 16}, {2, GL11.GL_UNSIGNED_SHORT, 0, 24}};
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
			GL45.glNamedBufferData(indices, list, GL15.GL_STATIC_DRAW);
			MemoryUtil.memFree(list);
		}
		GL45.glVertexArrayElementBuffer(vao, indices);
	}

	private static void upload() {
		boolean empty = SHOWN.isEmpty();
		if (grid == 0) {
			grid = GL45.glCreateBuffers();
			GL45.glNamedBufferStorage(grid, 16L + GRID * GRID / 4, GL45.GL_DYNAMIC_STORAGE_BIT);
			gridEmpty = false;
		}
		if (!empty || !gridEmpty) {
			int[] out = new int[4 + GRID * GRID / 16];
			if (!empty) {
				long[] first = SHOWN_AT.get(0);
				out[0] = (int) first[0] - GRID / 2;
				out[1] = (int) first[1] - GRID / 2;
				for (int i = SHOWN.size() - 1; i >= 0; i--) {
					int x = (int) SHOWN_AT.get(i)[0] - out[0];
					int z = (int) SHOWN_AT.get(i)[1] - out[1];
					if (x < 0 || z < 0 || x >= GRID || z >= GRID) {
						SHOWN.remove(i);
						SHOWN_AT.remove(i);
						continue;
					}
					int bit = x + z * GRID;
					out[4 + (bit >> 5)] |= 1 << (bit & 31);
					if (!NEAR.contains(SHOWN.get(i))) {
						out[4 + GRID * GRID / 32 + (bit >> 5)] |= 1 << (bit & 31);
					}
				}
			}
			GL45.glNamedBufferSubData(grid, 0L, out);
			gridEmpty = empty;
		}
		GL30.glBindBufferBase(GL31.GL_UNIFORM_BUFFER, BINDING, grid);
	}

	/** The changes to Voxy's own vertex shader: quads of tiles drawn here shrink to nothing. */
	static final String SHARED = """
			layout(binding = 21, std140) uniform FarlandReal {
			    ivec4 farlandFrom;
			    uvec4 farlandSolid[32];
			    uvec4 farlandClear[32];
			};
			#ifdef TRANSLUCENT
			#define farlandTiles farlandClear
			#else
			#define farlandTiles farlandSolid
			#endif

			""";
	static final String LEAVE_OUT = SHARED + """
			bool farlandLeftOut(uvec2 at) {
			    uint lvl = getLoDLevel(at);
			    if (lvl > 2u) return false;
			    ivec2 from = (getLoDPosition(at).xz << lvl) - farlandFrom.xy;
			    int size = 1 << lvl;
			    if (any(lessThan(from, ivec2(0))) || any(greaterThan(from + size, ivec2(64)))) return false;
			    for (int z = 0; z < size; z++) {
			        for (int x = 0; x < size; x++) {
			            uint bit = uint(from.x + x + (from.y + z) * 64);
			            if ((farlandTiles[bit >> 7u][(bit >> 5u) & 3u] & (1u << (bit & 31u))) == 0u) return false;
			        }
			    }
			    return true;
			}

			""";

	private static final String VERTEX = """
			#version 450 core
			layout(location = 0) in vec3 pos;
			layout(location = 1) in vec4 colour;
			layout(location = 2) in vec2 tex;
			layout(location = 3) in vec2 light;
			layout(location = 0) uniform mat4 view;
			layout(location = 1) uniform vec3 from;
			layout(location = 3) uniform vec3 part;
			layout(location = 2) uniform vec3 curve;
			layout(location = 0) out vec4 tint;
			layout(location = 1) out vec2 uv;
			layout(location = 2) out flat int kind;
			layout(binding = 1) uniform sampler2D lights;
			%s
			void main() {
			    vec2 l = vec2(mod(light.x, 256.0), mod(light.y, 256.0));
			    kind = int(light.y) / 256;
			    tint = vec4(colour.rgb * textureLod(lights, clamp(l / 256.0, vec2(0.5 / 16.0), vec2(15.5 / 16.0)), 0.0).rgb, colour.a);
			    uv = tex;
			    gl_Position = view * vec4(farlandBend((from + pos) - part, vec2(0), curve.xy, curve.z), 1.0);
			}
			""";
	private static final String FRAGMENT = """
			#version 450 core
			layout(location = 0) in vec4 tint;
			layout(location = 1) in vec2 uv;
			layout(location = 2) in flat int kind;
			layout(binding = 0) uniform sampler2D blocks;
			layout(location = 0) out vec4 colour;
			void main() {
			    vec4 c = kind == 2 ? textureLod(blocks, uv, 0.0) : texture(blocks, uv);
			    if (kind == 1 && c.a < 0.5 || kind == 2 && c.a < 0.1) discard;
			    // the lowest bits tell Voxy that this has its shadows already
			    colour = kind == 3 ? c * tint : vec4(c.rgb * tint.rgb, 1.0 / 255.0);
			}
			""";

	private static int shader(int type, String source) {
		int id = GL20.glCreateShader(type);
		GL20.glShaderSource(id, source);
		GL20.glCompileShader(id);
		if (GL20.glGetShaderi(id, GL20.GL_COMPILE_STATUS) == 0) {
			throw new IllegalStateException(GL20.glGetShaderInfoLog(id));
		}
		return id;
	}

	public static void draw(Viewport<?> view, boolean clear) {
		if (!ON || SHOWN.isEmpty() || broken) {
			return;
		}
		int oldProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
		int oldVao = GL11.glGetInteger(GL30.GL_VERTEX_ARRAY_BINDING);
		int oldUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
		boolean oldBlend = GL11.glIsEnabled(GL11.GL_BLEND);
		boolean oldCull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
		boolean oldMask = GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK);
		boolean oldTest = GL11.glIsEnabled(GL11.GL_DEPTH_TEST);
		int oldFunc = GL11.glGetInteger(GL11.GL_DEPTH_FUNC);
		int[] blend = {GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB), GL11.glGetInteger(GL14.GL_BLEND_DST_RGB), GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA), GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA)};
		int[] textures = new int[2];
		int[] samplers = new int[2];
		for (int i = 0; i < 2; i++) {
			GL13.glActiveTexture(GL13.GL_TEXTURE0 + i);
			textures[i] = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
			samplers[i] = GL11.glGetInteger(GL33.GL_SAMPLER_BINDING);
		}
		try {
			if (program == 0) {
				int id = GL20.glCreateProgram();
				GL20.glAttachShader(id, shader(GL20.GL_VERTEX_SHADER, VERTEX.replace("%s", VoxyCurve.BEND)));
				GL20.glAttachShader(id, shader(GL20.GL_FRAGMENT_SHADER, FRAGMENT));
				GL20.glLinkProgram(id);
				if (GL20.glGetProgrami(id, GL20.GL_LINK_STATUS) == 0) {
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
			GL11.glEnable(GL11.GL_DEPTH_TEST);
			GL11.glDepthFunc(GL11.GL_LEQUAL);
			GL11.glDepthMask(true);
			GL11.glEnable(GL11.GL_CULL_FACE);
			if (clear) {
				GL11.glEnable(GL11.GL_BLEND);
				GL14.glBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
			} else {
				GL11.glDisable(GL11.GL_BLEND);
			}
			float[] matrix = new Matrix4f(view.projection).mul(view.modelView).get(new float[16]);
			GL20.glUniformMatrix4fv(0, false, matrix);
			GL20.glUniform3f(2, VoxyCurve.radius(), VoxyCurve.start(), (float) (view.cameraY - Math.floor(view.cameraY / 32.0) * 32.0));
			// whole blocks first, the rest of the eye's place last: a corner that two tiles share comes out the same in both
			GL20.glUniform3f(3, (float) (view.cameraX - Math.floor(view.cameraX)), (float) (view.cameraY - Math.floor(view.cameraY)), (float) (view.cameraZ - Math.floor(view.cameraZ)));
			for (int n = 0; n < SHOWN.size(); n++) {
				// water behind water first: the list begins with what is looked at
				int i = clear ? SHOWN.size() - 1 - n : n;
				Tile tile = SHOWN.get(i);
				int quads = clear ? tile.clear : tile.solid;
				if (quads == 0 || clear && NEAR.contains(tile)) {
					continue;
				}
				long[] at = SHOWN_AT.get(i);
				GL20.glUniform3f(1, (float) (at[0] * 32.0 - Math.floor(view.cameraX)), (float) -Math.floor(view.cameraY), (float) (at[1] * 32.0 - Math.floor(view.cameraZ)));
				GL30.glBindVertexArray(tile.vao);
				if (clear) {
					org.lwjgl.opengl.GL32.glDrawElementsBaseVertex(GL11.GL_TRIANGLES, quads * 6, GL11.GL_UNSIGNED_INT, 0L, tile.solid * 4);
				} else {
					GL11.glDrawElements(GL11.GL_TRIANGLES, quads * 6, GL11.GL_UNSIGNED_INT, 0L);
				}
			}
		} catch (RuntimeException e) {
			broken = true;
			Farland.LOG.error("[farland] Drawing real blocks far away failed: they stay as Voxy draws them", e);
		} finally {
			GL20.glUseProgram(oldProgram);
			GL30.glBindVertexArray(oldVao);
			for (int i = 0; i < 2; i++) {
				GL45.glBindTextureUnit(i, textures[i]);
				GL33.glBindSampler(i, samplers[i]);
			}
			GL13.glActiveTexture(oldUnit);
			set(GL11.GL_BLEND, oldBlend);
			set(GL11.GL_CULL_FACE, oldCull);
			set(GL11.GL_DEPTH_TEST, oldTest);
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

	/** Sodium lets only those textures move that it draws itself. */
	private static final class Sprites {
		private static List<TextureAtlasSprite> moving;
		private static Object util;
		private static java.lang.reflect.Method mark;
		private static TextureAtlas of;

		static void move() {
			try {
				var atlas = Minecraft.getInstance().getModelManager().getAtlas(TextureAtlas.LOCATION_BLOCKS);
				if (moving == null || of != atlas || frame % 1200 == 0) {
					Class<?> c = Class.forName("net.caffeinemc.mods.sodium.api.texture.SpriteUtil");
					util = c.getField("INSTANCE").get(null);
					mark = c.getMethod("markSpriteActive", TextureAtlasSprite.class);
					var has = c.getMethod("hasAnimation", TextureAtlasSprite.class);
					List<TextureAtlasSprite> list = new ArrayList<>();
					for (TextureAtlasSprite s : atlas.getTextures().values()) {
						if ((boolean) has.invoke(util, s)) {
							list.add(s);
						}
					}
					moving = list;
					of = atlas;
				}
				for (TextureAtlasSprite s : moving) {
					mark.invoke(util, s);
				}
			} catch (ReflectiveOperationException | LinkageError e) {
				moving = List.of();
			}
		}
	}

	// ---- making

	private static void ask(WorldEngine world, long key, int made) {
		if (pool == null) {
			int n = Math.clamp(Runtime.getRuntime().availableProcessors() / 4, 1, 4);
			pool = new ThreadPoolExecutor(n, n, 10L, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), r -> {
				Thread t = new Thread(r, "farland-real");
				t.setDaemon(true);
				t.setPriority(Thread.NORM_PRIORITY - 1);
				return t;
			});
			pool.allowCoreThreadTimeOut(true);
		}
		ClientLevel level = Minecraft.getInstance().level;
		pool.execute(() -> {
			if (made != generation || level == null) {
				return;
			}
			Mesh mesh;
			boolean open = !closed(key);
			try {
				mesh = new Maker(world, level, (int) (key >> 32), (int) key).make(key, made, open);
			} catch (Throwable t) {
				if (!complained) {
					complained = true;
					Farland.LOG.error("[farland] Could not build the blocks of a far tile", t);
				}
				mesh = new Mesh(key, made, null, 0, 0, false);
			}
			READY.add(mesh);
		});
	}

	private static volatile boolean complained;

	/** One corner after the other, as the game hands them out. */
	private static final class Out implements VertexConsumer {
		ByteBuffer data = MemoryUtil.memAlloc(1 << 18);
		int count;
		int kind;
		float dx;
		float dy;
		float dz;

		@Override
		public VertexConsumer addVertex(float x, float y, float z) {
			if (this.data.capacity() < (this.count + 1) * STRIDE) {
				this.data = MemoryUtil.memRealloc(this.data, this.data.capacity() * 2);
			}
			int at = this.count++ * STRIDE;
			this.data.putFloat(at, x + this.dx).putFloat(at + 4, y + this.dy).putFloat(at + 8, z + this.dz).putInt(at + 12, -1);
			return this;
		}

		private int at() {
			return (this.count - 1) * STRIDE;
		}

		@Override
		public VertexConsumer setColor(int r, int g, int b, int a) {
			int at = this.at() + 12;
			this.data.put(at, (byte) r).put(at + 1, (byte) g).put(at + 2, (byte) b).put(at + 3, (byte) a);
			return this;
		}

		@Override
		public VertexConsumer setUv(float u, float v) {
			this.data.putFloat(this.at() + 16, u).putFloat(this.at() + 20, v);
			return this;
		}

		@Override
		public VertexConsumer setUv1(int u, int v) {
			return this;
		}

		@Override
		public VertexConsumer setUv2(int u, int v) {
			this.data.putShort(this.at() + 24, (short) (u & 255)).putShort(this.at() + 26, (short) (v & 255 | this.kind << 8));
			return this;
		}

		@Override
		public VertexConsumer setNormal(float x, float y, float z) {
			return this;
		}
	}

	/** A far tile as a small world of its own, read from what Voxy keeps of it. */
	private static final class Maker implements BlockAndTintGetter {
		private static final Map<BlockState, Boolean> FULL = java.util.Collections.synchronizedMap(new IdentityHashMap<>());
		private final Mapper mapper;
		private final WorldEngine world;
		private final ClientLevel level;
		private final int tx;
		private final int tz;
		private final int low;
		private final int high;
		private final long[][] sections;
		private final boolean[] looked;
		private final Map<ColorResolver, int[]> tints = new IdentityHashMap<>();
		private BlockState[] states = new BlockState[1024];
		private boolean[] full = new boolean[1024];
		private Biome[] biomes = new Biome[256];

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
		}

		private long @Nullable [] section(int sx, int sy, int sz) {
			if (sy < this.low || sy > this.high || sx < -1 || sx > 1 || sz < -1 || sz > 1) {
				return null;
			}
			int at = (sy - this.low) * 9 + (sz + 1) * 3 + sx + 1;
			if (!this.looked[at]) {
				this.looked[at] = true;
				WorldSection s = this.world.acquireIfExists(0, this.tx + sx, sy, this.tz + sz);
				if (s != null) {
					this.sections[at] = s.materialize().clone();
					s.release();
				}
			}
			return this.sections[at];
		}

		/** By blocks from the tile's corner. */
		private long id(int x, int y, int z) {
			long[] s = this.section(x >> 5, y >> 5, z >> 5);
			if (s != null) {
				return s[(y & 31) << 10 | (z & 31) << 5 | x & 31];
			}
			if ((x >> 5 | z >> 5) != 0) {
				// nothing of that level there: the land goes on, but for its top, which may show beside coarser land
				int ix = Math.clamp(x, 0, 31);
				int iz = Math.clamp(z, 0, 31);
				if (this.section(0, y >> 5, 0) != null) {
					// water goes on too: with nothing beside it, it would sink there and show its side
					long own = this.id(ix, y, iz);
					if (!Mapper.isAir(own) && !this.state(own).getFluidState().isEmpty()) {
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

		private BlockState state(long id) {
			if (Mapper.isAir(id)) {
				return Blocks.AIR.defaultBlockState();
			}
			int b = Mapper.getBlockId(id);
			if (b >= this.states.length) {
				this.states = java.util.Arrays.copyOf(this.states, b * 2);
				this.full = java.util.Arrays.copyOf(this.full, b * 2);
			}
			BlockState s = this.states[b];
			if (s == null) {
				s = this.states[b] = this.mapper.getBlockStateFromBlockId(b);
				this.full[b] = FULL.computeIfAbsent(s, k -> k.isSolidRender(EmptyBlockGetter.INSTANCE, BlockPos.ZERO));
			}
			return s;
		}

		private boolean isFull(long id) {
			this.state(id);
			return !Mapper.isAir(id) && this.full[Mapper.getBlockId(id)];
		}

		private Biome biome(int id) {
			if (id >= this.biomes.length) {
				this.biomes = java.util.Arrays.copyOf(this.biomes, id * 2);
			}
			Biome b = this.biomes[id];
			if (b == null) {
				var all = this.level.registryAccess().registryOrThrow(Registries.BIOME);
				var entry = this.mapper.getBiomeEntry(id);
				b = entry == null ? null : all.get(ResourceLocation.tryParse(entry.biome));
				if (b == null) {
					b = all.getOrThrow(Biomes.PLAINS);
				}
				this.biomes[id] = b;
			}
			return b;
		}

		@Override
		public BlockState getBlockState(BlockPos p) {
			return this.state(this.id(p.getX() - this.tx * 32, p.getY(), p.getZ() - this.tz * 32));
		}

		@Override
		public FluidState getFluidState(BlockPos p) {
			return this.getBlockState(p).getFluidState();
		}

		@Nullable
		@Override
		public BlockEntity getBlockEntity(BlockPos p) {
			return null;
		}

		@Override
		public float getShade(Direction side, boolean shade) {
			return this.level.getShade(side, shade);
		}

		@Override
		public LevelLightEngine getLightEngine() {
			return this.level.getLightEngine();
		}

		private int light(BlockPos p) {
			return Mapper.getLightId(this.id(p.getX() - this.tx * 32, p.getY(), p.getZ() - this.tz * 32));
		}

		@Override
		public int getBrightness(LightLayer layer, BlockPos p) {
			int l = this.light(p);
			return layer == LightLayer.SKY ? l & 15 : l >> 4 & 15;
		}

		@Override
		public int getRawBrightness(BlockPos p, int dark) {
			int l = this.light(p);
			return Math.max((l & 15) - dark, l >> 4 & 15);
		}

		@Override
		public int getBlockTint(BlockPos p, ColorResolver colour) {
			int x = Math.clamp(p.getX() - this.tx * 32, -1, 32);
			int z = Math.clamp(p.getZ() - this.tz * 32, -1, 32);
			int[] known = this.tints.computeIfAbsent(colour, c -> new int[34 * 34]);
			int at = x + 1 + (z + 1) * 34;
			if (known[at] == 0) {
				int r = Math.min(7, Minecraft.getInstance().options.biomeBlendRadius().get());
				int red = 0;
				int green = 0;
				int blue = 0;
				int n = 0;
				for (int dz = -r; dz <= r; dz++) {
					for (int dx = -r; dx <= r; dx++) {
						int id = this.top(x + dx, z + dz);
						int c = colour.getColor(this.biome(id), this.tx * 32 + x + dx, this.tz * 32 + z + dz);
						red += c >> 16 & 255;
						green += c >> 8 & 255;
						blue += c & 255;
						n++;
					}
				}
				known[at] = 0xFF000000 | red / n << 16 | green / n << 8 | blue / n;
			}
			return known[at] & 0xFFFFFF;
		}

		private final int[] tops = new int[48 * 48];

		/** The biome of a column. */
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
					found = this.top(Math.clamp(x, 0, 31), Math.clamp(z, 0, 31));
				}
				this.tops[at] = Math.max(found, 0) + 1;
			}
			return this.tops[at] - 1;
		}

		@Override
		public int getHeight() {
			return this.level.getHeight();
		}

		@Override
		public int getMinBuildHeight() {
			return this.level.getMinBuildHeight();
		}

		Mesh make(long key, int made, boolean open) {
			BlockRenderDispatcher blocks = Minecraft.getInstance().getBlockRenderer();
			Out solid = new Out();
			Out clear = new Out();
			try {
				RandomSource random = RandomSource.create();
				PoseStack pose = new PoseStack();
				BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
				for (int sy = this.low; sy <= this.high; sy++) {
					long[] s = this.section(0, sy, 0);
					if (s == null) {
						continue;
					}
					for (int i = 0; i < s.length; i++) {
						long id = s[i];
						if (Mapper.isAir(id)) {
							continue;
						}
						int x = i & 31;
						int z = i >> 5 & 31;
						int y = sy * 32 + (i >> 10);
						if (this.isFull(this.id(x, y + 1, z)) && this.isFull(this.id(x - 1, y, z)) && this.isFull(this.id(x + 1, y, z))
								&& this.isFull(this.id(x, y, z - 1)) && this.isFull(this.id(x, y, z + 1)) && this.isFull(this.id(x, y - 1, z))) {
							continue;
						}
						BlockState state = this.state(id);
						pos.set(this.tx * 32 + x, y, this.tz * 32 + z);
						FluidState fluid = state.getFluidState();
						if (!fluid.isEmpty()) {
							boolean through = ItemBlockRenderTypes.getRenderLayer(fluid) == RenderType.translucent();
							Out out = through ? clear : solid;
							out.kind = through ? 3 : 0;
							out.dx = x & 16;
							out.dy = y & ~15;
							out.dz = z & 16;
							blocks.renderLiquid(pos, this, out, state, fluid);
							out.dx = out.dy = out.dz = 0.0F;
						}
						if (state.getRenderShape() != RenderShape.MODEL) {
							continue;
						}
						var model = blocks.getBlockModel(state);
						ModelData data = model.getModelData(this, pos, state, ModelData.EMPTY);
						random.setSeed(state.getSeed(pos));
						for (RenderType type : model.getRenderTypes(state, random, data)) {
							boolean through = type == RenderType.translucent() || type == RenderType.tripwire();
							Out out = through ? clear : solid;
							out.kind = through ? 3 : type == RenderType.cutoutMipped() ? 1 : type == RenderType.cutout() ? 2 : 0;
							pose.pushPose();
							pose.translate((float) x, (float) y, (float) z);
							blocks.renderBatched(state, pos, this, pose, out, true, random, data, type);
							pose.popPose();
						}
					}
				}
				int count = solid.count + clear.count;
				if (count == 0) {
					return new Mesh(key, made, null, 0, 0, open);
				}
				ByteBuffer all = MemoryUtil.memAlloc(count * STRIDE);
				MemoryUtil.memCopy(MemoryUtil.memAddress(solid.data), MemoryUtil.memAddress(all), (long) solid.count * STRIDE);
				MemoryUtil.memCopy(MemoryUtil.memAddress(clear.data), MemoryUtil.memAddress(all) + (long) solid.count * STRIDE, (long) clear.count * STRIDE);
				return new Mesh(key, made, all, solid.count / 4, clear.count / 4, open);
			} finally {
				MemoryUtil.memFree(solid.data);
				MemoryUtil.memFree(clear.data);
			}
		}
	}
}
