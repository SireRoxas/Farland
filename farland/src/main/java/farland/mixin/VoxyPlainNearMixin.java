package farland.mixin;

import farland.voxy.VoxyNear;
import me.cortex.voxy.client.core.VoxyRenderSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/** As VoxyNearMixin, for the usual Voxy: it has the nearest distance it draws written down in the method itself. */
@Mixin(value = VoxyRenderSystem.class, remap = false)
abstract class VoxyPlainNearMixin {
   @ModifyConstant(method = "computeProjectionMat", constant = @Constant(floatValue = 16.0F), require = 0)
   private static float farland$near(float near) {
      return VoxyNear.near(near);
   }
}
