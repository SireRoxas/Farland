package farland.mixin;

import me.cortex.voxy.client.core.AbstractRenderPipeline;
import me.cortex.voxy.client.core.rendering.Viewport;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = AbstractRenderPipeline.class, remap = false)
abstract class VoxyRealMixin {
   @Inject(method = "runPipeline", at = @At("HEAD"), require = 0)
   private void farland$begin(Viewport<?> view, int a, int b, int c, CallbackInfo ci) {
      // (the shaders make the sea one level piece with it: without a size they do nothing)
      farland.voxy.VoxyReal.size(view.width, view.height);
      farland.voxy.VoxyReal.begin((AbstractRenderPipeline)(Object)this);
   }

   @Inject(method = "runPipeline", at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/AbstractRenderPipeline;postOpaquePreTranslucent(Lme/cortex/voxy/client/core/rendering/Viewport;I)V"), require = 0)
   private void farland$solid(Viewport<?> view, int a, int b, int c, CallbackInfo ci) {
      farland.voxy.VoxyReal.draw(view, false);
   }

   @Inject(method = "runPipeline", at = @At(value = "INVOKE", target = "Lme/cortex/voxy/client/core/rendering/section/backend/AbstractSectionRenderer;renderTranslucent(Lme/cortex/voxy/client/core/rendering/Viewport;)V"), require = 0)
   private void farland$clear(Viewport<?> view, int a, int b, int c, CallbackInfo ci) {
      farland.voxy.VoxyReal.draw(view, true);
   }
}
