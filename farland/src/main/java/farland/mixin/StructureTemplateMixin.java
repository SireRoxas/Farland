package farland.mixin;

import farland.Afar;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({StructureTemplate.class})
abstract class StructureTemplateMixin {
   @Inject(
      method = {"addEntitiesToWorld"},
      at = {@At("HEAD")},
      cancellable = true
   )
   private void farland$nobody(ServerLevelAccessor level, BlockPos pos, StructurePlaceSettings how, CallbackInfo ci) {
      if (level instanceof Afar) {
         ci.cancel();
      }
   }
}
