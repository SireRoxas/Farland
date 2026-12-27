# Mods needed to build

Farland is compiled against these mods but does not include them. Download them yourself and put them here
under these names. They are ignored by git: please do not commit them.

| File | What it is | Version used |
| --- | --- | --- |
| `freeterraforged.jar` | FreeTerraForged, NeoForge | 1.0.0071 |
| `lifeforged.jar` | the **official** Lifeforged, NeoForge (`stilllife_ftf_bridge-6.1.3-neoforge.jar`) | 6.1.3 |
| `neo-voxy.jar` | Neo-Voxy, NeoForge | 0.5.0 |
| `sodium.jar` | the inner Sodium jar (see below), for the page in Video Settings | 0.8.13 |

Sodium's NeoForge download is a wrapper. Open it as a zip and take
`META-INF/jarjar/net.caffeinemc.sodium-neoforge-…-mod.jar` out of it; that one is `sodium.jar`.
