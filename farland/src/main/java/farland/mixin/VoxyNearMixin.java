package farland.mixin;

import me.cortex.voxy.client.core.VoxyRenderSystem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = VoxyRenderSystem.class, remap = false)
abstract class VoxyNearMixin {
   @ModifyVariable(method = "computeProjectionMat", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
   private float farland$near(float near) {
      return farland.voxy.VoxyNear.near(near);
   }
}
