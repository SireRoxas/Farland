package farland.mixin;

import me.cortex.voxy.client.core.rendering.Viewport;
import me.cortex.voxy.client.core.rendering.hierachical.HierarchicalOcclusionTraverser;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = HierarchicalOcclusionTraverser.class, remap = false)
abstract class VoxyCurveMixin {
   @Inject(method = "bindings", at = @At("RETURN"), require = 0)
   private void farland$curve(Viewport<?> viewport, CallbackInfo ci) {
      farland.voxy.VoxyCurve.upload();
   }
}
