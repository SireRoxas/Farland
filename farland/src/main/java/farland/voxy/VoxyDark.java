package farland.voxy;

import me.cortex.voxy.common.voxelization.VoxelizedSection;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.other.Mapper;

/** Real chunks can reach Voxy before their light: they would stay black. The far land that lay there knows how light it is. */
public final class VoxyDark {
	private VoxyDark() {
	}

	public static void light(WorldEngine engine, VoxelizedSection real) {
		WorldSection far = engine.acquireIfExists(0, real.x >> 1, real.y >> 1, real.z >> 1);
		if (far == null) {
			return;
		}
		try {
			long[] was = Voxys.blocksIfThere(far);
			if (was == null) {
				return;
			}
			int base = (real.x & 1) << 4 | (real.z & 1) << 9 | (real.y & 1) << 14;
			long[] now = real.section;
			int air = 0;
			int dark = 0;
			for (int i = 0; i < 4096; i++) {
				if (Mapper.isAir(now[i])) {
					air++;
					if ((Mapper.getLightId(now[i]) & 15) == 0 && (Mapper.getLightId(was[at(base, i)]) & 15) > 8) {
						dark++;
					}
				}
			}
			// a few are caves and overhangs, most of them is light that has not come yet
			if (dark < 64 || dark * 4 < air * 3) {
				return;
			}
			for (int i = 0; i < 4096; i++) {
				int old = Mapper.getLightId(was[at(base, i)]);
				if ((Mapper.getLightId(now[i]) & 15) == 0 && (old & 15) != 0) {
					now[i] = Mapper.withLight(now[i], Mapper.getLightId(now[i]) | old & 15);
				}
			}
			for (int lvl = 1; lvl <= 4; lvl++) {
				int from = VoxelizedSection.getBaseIndexForLevel(lvl);
				for (int i = 0; i < 4096 >> 3 * lvl; i++) {
					long id = now[from + i];
					if (Mapper.isAir(id) && (Mapper.getLightId(id) & 15) == 0) {
						now[from + i] = Mapper.withLight(id, 15);
					}
				}
			}
		} finally {
			far.release();
		}
	}

	private static int at(int base, int i) {
		return base | i & 15 | (i >> 4 & 15) << 5 | (i >> 8) << 10;
	}
}
