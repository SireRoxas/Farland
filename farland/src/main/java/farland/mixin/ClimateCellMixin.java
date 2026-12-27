package farland.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.cell.heightmap.Heightmap;
import farland.Bare;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(
   targets = {"stilllife.ftfbridge.StillLifeClimateBridge"},
   remap = false
)
abstract class ClimateCellMixin {
   @WrapOperation(
      method = {"terrainCell"},
      at = {@At(
         value = "INVOKE",
         target = "Letcodehome/freeterraforged/world/worldgen/cell/heightmap/Heightmap;apply(Letcodehome/freeterraforged/world/worldgen/cell/Cell;FFZ)V"
      )},
      require = 0
   )
   private static void farland$known(Heightmap map, Cell cell, float x, float z, boolean climate, Operation<Void> original) {
      Bare.at(map, cell, x, z, () -> original.call(new Object[]{map, cell, x, z, climate}));
   }
}
