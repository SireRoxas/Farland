package farland.mixin;

import me.cortex.voxy.client.core.gl.shader.ShaderLoader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ShaderLoader.class, remap = false)
abstract class VoxyCurveShaderMixin {
   @Inject(method = "parse", at = @At("RETURN"), cancellable = true, require = 0)
   private static void farland$bent(String name, CallbackInfoReturnable<String> cir) {
      String to = farland.voxy.VoxyCurve.change(name, cir.getReturnValue());
      if (to != cir.getReturnValue()) {
         cir.setReturnValue(to);
      }
   }
}
