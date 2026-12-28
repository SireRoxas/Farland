package farland.voxy;

import farland.LodTile;
import it.unimi.dsi.fastutil.longs.Long2ByteMap;
import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import java.util.Arrays;
import java.util.concurrent.locks.ReentrantLock;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.other.Mapper;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Writes generated {@link LodTile}s into Voxy's {@link WorldEngine} as coarse leaf sections while
 * respecting {@link VoxyLodTree} locking and real-chunk ownership rules.
 */
final class VoxyWriter {
	/** Extra open-sky sections written above terrain so neighboring tall peaks have lit air in front of them. */
	private static final int SKY_SECTIONS = 3;
	private static final long[] SKY = new long[VoxyLodTree.VOXELS];

	static {
		Arrays.fill(SKY, VoxyLodTree.UNWRITTEN);
	}

	private final WorldEngine engine;
	private final Mapper mapper;
	private final VoxyLodTree.RealChunks real;
	private final Reference2IntOpenHashMap<BlockState> blockIds = new Reference2IntOpenHashMap<>();
	private final Reference2IntOpenHashMap<Holder<Biome>> biomeIds = new Reference2IntOpenHashMap<>();
	private BlockState lastBlockState;
	private int lastBlockId;
	private Holder<Biome> lastBiome;
	private int lastBiomeId;

	private final long[] data = new long[VoxyLodTree.VOXELS];
	private final long[] colMasks = new long[32 * 32];
	private boolean allRealMasksZero;
	private final int[] tints = new int[32 * 32];
	private final Long2ByteOpenHashMap pendingParentBits = new Long2ByteOpenHashMap(64);
	private final Long2ByteOpenHashMap nextParentBits = new Long2ByteOpenHashMap(32);

	VoxyWriter(WorldEngine engine) {
		this.engine = engine;
		this.mapper = engine.getMapper();
		this.real = VoxyLodTree.real(engine);
		this.blockIds.defaultReturnValue(-1);
		this.biomeIds.defaultReturnValue(-1);
	}

	void writeGroup(LodTile[] group) {
		LodTile first = group[0];
		int shift = WorldEngine.MAX_LOD_LAYER - first.lvl;
		if (shift == 0) {
			for (LodTile tile : group) {
				this.writeLocked(tile.tileX, tile.tileZ, tile);
			}
			return;
		}
		this.writeLocked(first.tileX >> shift, first.tileZ >> shift, group);
	}

	/** In place of land that is not known yet: that which is coarser, in smaller pieces. False if there is none. */
	boolean hold(LodTile[] group) {
		LodTile first = group[0];
		int shift = WorldEngine.MAX_LOD_LAYER - first.lvl;
		ReentrantLock lock = VoxyLodTree.lock(first.tileX >> shift, first.tileZ >> shift);
		lock.lock();
		try {
			return VoxyLodTree.split(this.engine, this.real, first, first.lvl);
		} finally {
			lock.unlock();
		}
	}

	private void writeLocked(int lvl4X, int lvl4Z, LodTile... tiles) {
		ReentrantLock lock = VoxyLodTree.lock(lvl4X, lvl4Z);
		lock.lock();
		try {
			this.pendingParentBits.clear();
			int childLvl = tiles[0].lvl;
			if (childLvl >= 1) {
				this.real.markCoarseMacro(lvl4X, lvl4Z);
			}
			for (LodTile tile : tiles) {
				this.writeTile(tile);
			}
			// Link all newly populated sibling children to their shared parent(s) in one atomic pass
			// so Voxy never splits a coarse parent before all 4 horizontal children have their voxels written.
			if (!this.pendingParentBits.isEmpty() && childLvl < WorldEngine.MAX_LOD_LAYER) {
				VoxyLodTree.split(this.engine, this.real, tiles[0], childLvl + 1);
				this.flushParentLinks(childLvl + 1);
			}
			this.trim(tiles);
		} finally {
			this.pendingParentBits.clear();
			this.nextParentBits.clear();
			lock.unlock();
		}
	}

	private void trim(LodTile[] tiles) {
		it.unimi.dsi.fastutil.longs.LongOpenHashSet seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		for (int lvl = Math.max(1, tiles[0].lvl); lvl <= WorldEngine.MAX_LOD_LAYER; lvl++) {
			for (LodTile tile : tiles) {
				int x = tile.tileX >> lvl - tile.lvl;
				int z = tile.tileZ >> lvl - tile.lvl;
				if (seen.add(packSectionPos(x, lvl, z))) {
					int low = (tile.voxelMinY << tile.lvl) >> 5 + lvl;
					int high = (tile.voxelMinY + tile.voxelsY - 1 << tile.lvl) >> 5 + lvl;
					VoxyLodTree.trim(this.engine, lvl, x, z, low, high);
				}
			}
		}
	}

	private int[] finer;

	private void writeTile(LodTile tile) {
		int maxSolidY = tile.maxSolidY();
		if (maxSolidY < 0) {
			return;
		}
		VoxyNear.raise(tile.lvl, tile.tileX, tile.tileZ, tile.voxelMinY + maxSolidY + 1 << tile.lvl);
		// (cells of 128 blocks: a tile of 32 voxels has one of them or more, or is a part of one)
		int cells = Math.max(1, 32 << tile.lvl >> 7);
		int wide = 32 / cells;
		for (int cz = 0; cz < cells; cz++) {
			for (int cx = 0; cx < cells; cx++) {
				int top = -1;
				for (int i = 0; i < wide * wide; i++) {
					top = Math.max(top, tile.columnTop((cz * wide + i / wide) * 32 + cx * wide + i % wide));
				}
				if (top >= 0) {
					VoxyNear.raiseFine((tile.tileX << 5 + tile.lvl >> 7) + cx, (tile.tileZ << 5 + tile.lvl >> 7) + cz, tile.voxelMinY + top + 1 << tile.lvl);
				}
			}
		}
		int minSection = Math.floorDiv(tile.voxelMinY, 32);
		int maxSection = Math.min(
				Math.floorDiv(tile.voxelMinY + tile.voxelsY - 1, 32),
				Math.floorDiv(tile.voxelMinY + maxSolidY, 32) + SKY_SECTIONS
		);
		this.allRealMasksZero = this.real.fillColumnMasks(tile.lvl, tile.tileX, tile.tileZ, this.colMasks);
		for (int col = 0; col < this.tints.length; col++) {
			this.tints[col] = this.biomeId(tile.tints[col]);
		}
		this.finer = tile.lvl == 0 ? null : VoxyLodTree.finerTops(this.engine, tile.lvl, tile.tileX, tile.tileZ,
				minSection, Math.floorDiv(tile.voxelMinY + tile.voxelsY - 1, 32));
		int rockTop = tile.sharedRockTop();
		int rockCount = -1;
		int highestSolid = Integer.MIN_VALUE;
		for (int sy = minSection; sy <= maxSection; sy++) {
			int base = sy * 32 - tile.voxelMinY;
			long[] sectionData = this.data;
			int count;
			if (base > maxSolidY) {
				sectionData = SKY;
				count = 0;
			} else if (base >= 0 && base + 31 <= rockTop && tile.states[0] != null) {
				if (rockCount < 0) {
					rockCount = this.buildRock(tile.states[0], sectionData);
				}
				count = rockCount;
			} else {
				count = this.build(tile, base, maxSolidY, sectionData);
			}
			if (count > 0) {
				highestSolid = sy;
			} else if (highestSolid == Integer.MIN_VALUE || sy > highestSolid + SKY_SECTIONS) {
				continue;
			}
			this.place(tile.lvl, tile.tileX, sy, tile.tileZ, sectionData, count);
		}
	}

	private int buildRock(BlockState rock, long[] out) {
		int id = this.blockId(rock);
		for (int col = 0; col < 1024; col++) {
			out[col] = Mapper.composeMappingId((byte) 0, id, this.tints[col]);
		}
		for (int n = 1024; n < out.length; n *= 2) {
			System.arraycopy(out, 0, out, n, n);
		}
		return VoxyLodTree.isNotAirInt(out[0]) * out.length;
	}

	private int build(LodTile tile, int baseY, int maxSolidY, long[] out) {
		int from = Math.max(0, -baseY);
		int to = Math.min(32, maxSolidY - baseY + 1);
		if (from > 0) {
			Arrays.fill(out, 0, from * 1024, Mapper.airWithLight(0));
		}
		if (to < 32) {
			Arrays.fill(out, to * 1024, out.length, VoxyLodTree.UNWRITTEN);
		}
		int count = 0;
		for (int col = 0; col < 1024; col++) {
			int biome = this.tints[col];
			int src = col * tile.voxelsY + baseY;
			for (int ly = from; ly < to; ly++) {
				int i = src + ly;
				BlockState state = tile.states[i];
				long id;
				if (state == null) {
					id = Mapper.airWithLight(tile.light[i]);
				} else {
					id = Mapper.composeMappingId(tile.light[i], this.blockId(state), biome);
					count += VoxyLodTree.isNotAirInt(id);
				}
				out[col + (ly << 10)] = id;
			}
		}
		return count;
	}

	private void place(int lvl, int x, int y, int z, long[] data, int count) {
		if (lvl == 0) {
			this.placeLevel0(x, y, z, data, count);
			return;
		}
		if (!this.allRealMasksZero && VoxyLodTree.allReal(this.real, lvl, x, y, z)) {
			return;
		}
		WorldSection section = this.engine.acquire(lvl, x, y, z);
		try {
			long[] raw = Voxys.blocks(section);
			byte children = section.getNonEmptyChildren();
			boolean changed = false;
			boolean hasAnyBlocks = false;
			boolean isComplete = this.real.complete;
			int sides = 0;
			if (this.allRealMasksZero && isComplete) {
				hasAnyBlocks = count > 0;
				changed = !Arrays.equals(raw, data);
				if (changed) {
					sides = VoxyLodTree.sides(raw, data);
					System.arraycopy(data, 0, raw, 0, data.length);
				}
			} else {
				sides = VoxyLodTree.unwritten(raw) ? 0b111111 : 0;
				for (int ly = 0; ly < 32; ly++) {
					long yMask = VoxyLodTree.RealChunks.voxelSectionMask(lvl, y, ly);
					int sliceBase = ly << 10;
					for (int col = 0; col < 1024; col++) {
						int i = sliceBase + col;
						long old = raw[i];
						if ((this.colMasks[col] & yMask) != 0L) {
							if (!Mapper.isAir(old)) {
								hasAnyBlocks = true;
							}
							continue;
						}
						if (!isComplete && old != 0L && old != VoxyLodTree.UNWRITTEN) {
							if (!Mapper.isAir(old)) {
								hasAnyBlocks = true;
							}
							continue;
						}
						long next = data[i];
						if (!Mapper.isAir(next)) {
							hasAnyBlocks = true;
						}
						if (old != next) {
							if (VoxyLodTree.looksOther(old, next)) {
								sides |= VoxyLodTree.sidesAt(i);
							}
							raw[i] = next;
							changed = true;
						}
					}
				}
			}
			if (changed) {
				this.engine.markDirty(section, WorldEngine.UPDATE_TYPE_BLOCK_BIT, sides);
			}
			if (hasAnyBlocks || children != 0) {
				this.queueParentLink(section);
			}
			if (children == 0) {
				return;
			}
			int missing = ~children & 0xFF;
			for (int o = 0; o < 8; o++) {
				int top = this.finer[o & 3];
				if (top != Integer.MIN_VALUE && y * 2 + (o >> 2) > top) {
					missing &= ~VoxyLodTree.childBit(o & 1, o >> 2, o >> 1 & 1);
				}
			}
			for (int q = 0; lvl == 1 && q < 4; q++) {
				if (!VoxyReal.drawn(x * 2 + (q & 1), z * 2 + (q >> 1))) {
					missing |= children & (VoxyLodTree.childBit(q & 1, 0, q >> 1) | VoxyLodTree.childBit(q & 1, 1, q >> 1));
				}
			}
			VoxyLodTree.fillOctants(this.engine, this.real, section, data, missing);
			if (lvl == 1) {
				VoxyLodTree.patchLevel0Children(this.engine, this.real, section, data, children);
			}
		} finally {
			section.release();
		}
	}

	private void placeLevel0(int x, int y, int z, long[] data, int count) {
		if (!this.allRealMasksZero && VoxyLodTree.allReal(this.real, 0, x, y, z)) {
			return;
		}
		WorldSection section = this.engine.acquire(0, x, y, z);
		try {
			long[] raw = Voxys.blocks(section);
			int delta = 0;
			int sides;
			boolean isComplete = this.real.complete;
			if (this.allRealMasksZero && isComplete) {
				if (Arrays.equals(raw, data)) {
					if (section.getNonEmptyChildren() != 0) {
						this.queueParentLink(section);
					}
					return;
				}
				sides = VoxyLodTree.sides(raw, data);
				System.arraycopy(data, 0, raw, 0, data.length);
				delta = count - section.getNonEmptyBlockCount();
			} else {
				boolean changed = false;
				sides = VoxyLodTree.unwritten(raw) ? 0b111111 : 0;
				for (int ly = 0; ly < 32; ly++) {
					long yMask = VoxyLodTree.RealChunks.voxelSectionMask(0, y, ly);
					int sliceBase = ly << 10;
					for (int col = 0; col < 1024; col++) {
						if ((this.colMasks[col] & yMask) != 0L) {
							continue;
						}
						int i = sliceBase + col;
						long old = raw[i];
						if (!isComplete && old != 0L && old != VoxyLodTree.UNWRITTEN) {
							continue;
						}
						long next = data[i];
						if (old == next) {
							continue;
						}
						raw[i] = next;
						if (VoxyLodTree.looksOther(old, next)) {
							sides |= VoxyLodTree.sidesAt(i);
						}
						delta += VoxyLodTree.isNotAirInt(next) - VoxyLodTree.isNotAirInt(old);
						changed = true;
					}
				}
				if (!changed) {
					if (section.getNonEmptyChildren() != 0) {
						this.queueParentLink(section);
					}
					return;
				}
			}
			section.addNonEmptyBlockCount(delta);
			boolean stateChanged = section.updateLvl0State();
			this.engine.markDirty(
					section,
					WorldEngine.UPDATE_TYPE_BLOCK_BIT | (stateChanged ? WorldEngine.UPDATE_TYPE_CHILD_EXISTENCE_BIT : 0),
					sides
			);
			if (section.getNonEmptyChildren() != 0) {
				this.queueParentLink(section);
			}
		} finally {
			section.release();
		}
	}

	private void queueParentLink(WorldSection child) {
		if (child.lvl >= WorldEngine.MAX_LOD_LAYER) {
			return;
		}
		int bit = VoxyLodTree.childBit(child.x & 1, child.y & 1, child.z & 1);
		long parentPos = packSectionPos(child.x >> 1, child.y >> 1, child.z >> 1);
		byte prev = this.pendingParentBits.get(parentPos);
		this.pendingParentBits.put(parentPos, (byte) (prev | bit));
	}

	private void flushParentLinks(int startParentLvl) {
		Long2ByteOpenHashMap current = this.pendingParentBits;
		Long2ByteOpenHashMap next = this.nextParentBits;
		for (int lvl = startParentLvl; lvl <= WorldEngine.MAX_LOD_LAYER && !current.isEmpty(); lvl++) {
			next.clear();
			for (Long2ByteMap.Entry entry : current.long2ByteEntrySet()) {
				long packed = entry.getLongKey();
				byte bits = entry.getByteValue();
				int px = unpackX(packed);
				int py = unpackY(packed);
				int pz = unpackZ(packed);
				WorldSection parent = this.engine.acquire(lvl, px, py, pz);
				try {
					byte before = parent.getNonEmptyChildren();
					byte after = (byte) (before | bits);
					if (after == before) {
						continue;
					}
					parent._unsafeSetNonEmptyChildren(after);
					this.engine.markDirty(parent, WorldEngine.UPDATE_TYPE_CHILD_EXISTENCE_BIT, 0);
					if (before == 0 && lvl < WorldEngine.MAX_LOD_LAYER) {
						int grandBit = VoxyLodTree.childBit(px & 1, py & 1, pz & 1);
						long grandPos = packSectionPos(px >> 1, py >> 1, pz >> 1);
						byte grandPrev = next.get(grandPos);
						next.put(grandPos, (byte) (grandPrev | grandBit));
					}
				} finally {
					parent.release();
				}
			}
			Long2ByteOpenHashMap swap = current;
			current = next;
			next = swap;
		}
	}

	private static long packSectionPos(int x, int y, int z) {
		return (x & 0xFFFFFFL) | ((z & 0xFFFFFFL) << 24) | ((y & 0xFFFFL) << 48);
	}

	private static int unpackX(long packed) {
		return (int) ((packed << 40) >> 40);
	}

	private static int unpackZ(long packed) {
		return (int) ((packed << 16) >> 40);
	}

	private static int unpackY(long packed) {
		return (int) (packed >> 48);
	}

	private int blockId(BlockState state) {
		if (state == this.lastBlockState) {
			return this.lastBlockId;
		}
		int id = this.blockIds.getInt(state);
		if (id < 0) {
			id = this.mapper.getIdForBlockState(state);
			this.blockIds.put(state, id);
		}
		this.lastBlockState = state;
		this.lastBlockId = id;
		return id;
	}

	private int biomeId(Holder<Biome> biome) {
		if (biome == null) {
			return 0;
		}
		if (biome == this.lastBiome) {
			return this.lastBiomeId;
		}
		int id = this.biomeIds.getInt(biome);
		if (id < 0) {
			id = this.mapper.getIdForBiome(biome);
			this.biomeIds.put(biome, id);
		}
		this.lastBiome = biome;
		this.lastBiomeId = id;
		return id;
	}
}
