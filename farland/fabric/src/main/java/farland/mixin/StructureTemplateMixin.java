package farland.mixin;

import farland.Afar;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerLevelAccessor;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** As the one of the main sources: NeoForge has another method for this. */
@Mixin(StructureTemplate.class)
abstract class StructureTemplateMixin {
   @Inject(method = "placeEntities(Lnet/minecraft/world/level/ServerLevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Mirror;Lnet/minecraft/world/level/block/Rotation;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/levelgen/structure/BoundingBox;Z)V", at = @At("HEAD"), cancellable = true)
   private void farland$nobody(
      ServerLevelAccessor level, BlockPos pos, Mirror mirror, Rotation turn, BlockPos pivot, BoundingBox box, boolean finish, CallbackInfo ci
   ) {
      if (level instanceof Afar) {
         ci.cancel();
      }
   }
}
