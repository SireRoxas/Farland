package farland.mixin;

import etcodehome.freeterraforged.world.worldgen.cell.heightmap.FilteredChunkCache;
import etcodehome.freeterraforged.world.worldgen.cell.heightmap.RawChunkCache;
import farland.Afar;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

@Mixin(
   value = {FilteredChunkCache.class, RawChunkCache.class},
   remap = false
)
abstract class LandCacheMixin {
   @ModifyConstant(
      method = {"generateRegion", "getRawChunk"},
      constant = {@Constant(
         intValue = 2048
      )},
      require = 0
   )
   private int farland$room(int usual) {
      return Afar.ROOM;
   }
}
