package farland.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import etcodehome.freeterraforged.world.worldgen.cell.heightmap.FilteredChunkCache;
import etcodehome.freeterraforged.world.worldgen.cell.heightmap.RawChunkCache;
import farland.Afar;
import farland.Bare;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** More room for land that is known, while a world is open. (Not @ModifyConstant: only one mod can have that, and WGAccel wants it too.) */
@Mixin(value = {FilteredChunkCache.class, RawChunkCache.class}, remap = false)
abstract class LandCacheMixin {
   @ModifyExpressionValue(method = {"generateRegion", "getRawChunk"}, at = @At(value = "CONSTANT", args = "intValue=2048"), require = 0)
   private int farland$room(int usual) {
      return Bare.on ? Math.max(usual, Afar.ROOM) : usual;
   }
}
