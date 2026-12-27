# Farland for Fabric (experimental)

**Not tested in the game yet.** It builds, and every name of Minecraft it uses exists on Fabric, but nobody has started it.

It needs the Fabric versions of FreeTerraForged and Still Life, a Fabric build of Lifeforged with `FarGround` (see `../lifeforged`), and
Voxy 0.2.16 with Roxy for Minecraft 1.21.1.

Only what is different on Fabric is here: the start (`Farland`), what only the loader knows (`Loader`) and a few mixins. Classes here
replace the ones of the same name in `../src`; everything else is shared.

`build.gradle` is a build of its own, run from this folder. It has not been tried yet either. In `libs/` it needs
`freeterraforged-fabric.jar`, `lifeforged-fabric.jar` and `sodium-fabric.jar`, and `neo-voxy.jar` in `../libs/`.
