# Lifeforged (Modified)

Changes to [Lifeforged](https://github.com/sondre2502/lifeforged_sondre) 6.1.3 by Sondre and jhurdme, under its
[MIT license](LICENSE). This is not an official version: please do not report problems with it to them.

The build takes the official jar from `libs/lifeforged.jar`, and adds or replaces these classes:

**Changed files**
- `StillLifeClimateBridge`: biome questions about places that are not being generated (maps, previews) are answered without erosion, which is much faster.
- `FtfTerrain`: bottom slabs no longer count as ground, so snow does not float above them.

**New files**
- `SlabGround`: the slab check used above.
- `FarGround`, `FarCells`, `FarStand`, `Blur`: the ground of a single far column, without generating its chunk. Farland is built on this.
- `FarCaves`: where caves open to the surface.
- `FarCrater`: the lava lakes of volcanoes.
- `mixin/Far…`: the hooks for all of this.

`FarPlants`, `FarSprites`, `FarPopIn` and some of the mixins improve SeedGen Vulkanite, which Farland does not need.
They reach it by name and do nothing when it is not installed.
