<img src="icon.png" width="96" align="left" alt="">

# Farland

*See that mountain?*

Farland draws land you have never visited, straight from the world seed. It fills
[Voxy](#credits-and-licenses)'s distant terrain for worlds made with FreeTerraForged, Still Life and Lifeforged,
so the land on the horizon is the land you will find when you get there.


<br clear="left">

## What it does

- Far land made from the seed, with the biomes, rock, snow, trees and sea ice of the real world.
- Land near you, or that you zoom in on, is made exactly as the game would generate it. Farther away it is simplified.
- Zoomed in far enough, distant land is drawn with the game's own block models.
- Caves that open to the surface can be seen from afar.
- Chunks you have already explored are kept as they are.

## Needs

- Minecraft 1.21.1, NeoForge 21.1.268 or newer
- FreeTerraForged 1.0.0071
- Still Life, and **Lifeforged (Modified)**, which is built here. It replaces the official Lifeforged jar.
- One of these, for drawing:
  - Neo-Voxy 0.5.0
  - Voxy 0.2.16-beta (the one for Minecraft 1.21.11) together with Roxy 0.5.1
- Sodium, for the settings page

Other versions may work but have not been tested. Neither have shaders and multiplayer.
Farland needs access to the world generator, so for now it is meant for singleplayer worlds.

## Settings

Video Settings → Farland, saved in `config/farland.json`.

| Setting | What it does |
| --- | --- |
| Enable Seedgen | Turns far land from the seed on or off. |
| Land distance | How far out land is made, separately from Voxy's render distance. Land past Voxy's distance is prepared in advance; it shows once Voxy's distance is raised. |
| Threads | How many processor threads make land. Automatic is half of what the processor has, 8 at most. Fewer leave more for the game, and the distance fills in more slowly. |
| Cave Entrances | Shows caves that open to the surface. |
| Trees | Trees, plants, snow and icebergs in the distance. |

## Building

You need Java 21 and the mods listed in [`libs/README.md`](libs/README.md).

```
./gradlew assemble
```

This makes two jars, which belong together:

- `build/libs/farland-0.7.3.jar`
- `lifeforged/build/libs/Lifeforged (Modified).jar`

## How the code is laid out

- `src/main/java/farland`: makes the land. `LandTiles` builds the tiles, `Woods` grows the trees, `Ice` the sea ice.
- `src/main/java/farland/voxy`: hands it to Voxy. `Voxys` knows which of the two Voxys is there, `VoxySession` decides what is made next, `VoxyReal` draws what is zoomed in on, `FarMenu` is the settings page.
- `src/main/java/farland/mixin`: hooks into Minecraft and Voxy. Those with `Plain` in their name are for the usual Voxy only.
- `src/main/java/farland/Loader.java`: the little that is different from one mod loader to the other.
- `fabric`: an experimental version for Fabric that nobody has started yet. See its [README](fabric/README.md).
- `lifeforged`: the changes to Lifeforged. See its [README](lifeforged/README.md).

## Credits and licenses

Farland is under the [MIT license](LICENSE).

- **FreeTerraForged** (MIT): Farland began as an adaptation of its Voxy integration, and much of `farland/voxy` still comes from it. Its license is in [`LICENSE-FreeTerraForged.txt`](LICENSE-FreeTerraForged.txt).
- **Lifeforged** by Sondre and jhurdme (MIT): the ground, strata and snow rules. Its license is in [`lifeforged/LICENSE`](lifeforged/LICENSE).
- **Voxy** and **Neo-Voxy** (All Rights Reserved) are not included. Farland hooks into them while the game runs. The formula for the curved world in `VoxyCurve` was rewritten to match Neo-Voxy's, and a few single shader lines are repeated in order to find and replace them.
- **Still Life** by Jayzet (All Rights Reserved) is not included.

- AI Disclaimer: AI was used significantly during the course of this mods development.

- AI was NOT used for any of the mods assets, the icon art was handdrawn (digitally).
