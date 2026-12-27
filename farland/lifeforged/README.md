# Lifeforged (Modified)

Changes to [Lifeforged](https://github.com/sondre2502/lifeforged_sondre) 6.1.3 by Sondre and jhurdme, under its
[MIT license](LICENSE). This is not an official version: please do not report problems with it to them.

The build takes the official jar from `libs/lifeforged.jar`, and adds or replaces these classes:

These are the same changes as in the pull request to Lifeforged. Once they are in an official version, this folder is not needed any more.

**Changed files**
- `DecorateSnowFeatureMixin`: works with FreeTerraForged 1.0.0069 and newer too, where Lifeforged 6.1.3 stops the game at the start.
- `StillLifeClimateBridge`: quick heights have a cache of their own, so that they never get into chunks that are being generated.
- `FtfTerrain`: bottom slabs no longer count as ground, so snow does not float above them.
- `UnifiedBiomeSourceMixin`: remembers biomes on threads that ask for distant ground.

**New files**
- `FarGround`, `FarCells`, `FarStand`, `Blur`: the ground of a single far column, without generating its chunk. Farland is built on this.
- `FarCaves`: where caves open to the surface.
- `FarCrater`: the lava lakes of volcanoes.
- `mixin/NoiseChunkAccessor`: how high the noise of a chunk reaches.
