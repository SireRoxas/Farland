package farland.mixin;

import farland.Farland;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Voxy asks for the sea's level once, while its renderer is made, and the world can be missing then: all water but the
 * nearest lay a block too high, and every ring and tile of another level showed as a line.
 */
@Mixin(targets = "me.cortex.voxy.client.core.rendering.section.backend.mdic.MDICSectionRenderer", remap = false)
abstract class VoxySeaMixin {
   @Unique
   private static float farland$had = Float.NaN;

   @Redirect(method = "*", at = @At(value = "FIELD", opcode = org.objectweb.asm.Opcodes.GETFIELD,
      target = "Lme/cortex/voxy/client/core/rendering/section/backend/mdic/MDICSectionRenderer;fluidDatumY:F"), require = 0)
   private float farland$sea(@org.spongepowered.asm.mixin.injection.Coerce Object self) {
      float had = this.fluidDatumY;
      var level = Minecraft.getInstance().level;
      float is = level == null ? had : level.getSeaLevel() - 0.109375F;
      if (had != farland$had) {
         farland$had = had;
         Farland.LOG.info("[farland] Voxy's sea lies at {}, the world's at {}", had, is);
      }

      return is;
   }

   @org.spongepowered.asm.mixin.Shadow
   @org.spongepowered.asm.mixin.Final
   private float fluidDatumY;
}
