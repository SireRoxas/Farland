package farland.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import me.cortex.voxy.client.core.gl.shader.ShaderLoader;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(value = ShaderLoader.class, remap = false)
abstract class VoxyCurveShaderMixin {
   /** Around all of it: another mod that changes Voxy's shaders too (WGAccel does) ends the method with its own, and Farland's part was left out. */
   @WrapMethod(method = "parse", require = 0)
   private static String farland$bent(String name, Operation<String> usual) {
      return farland.voxy.VoxyCurve.change(name, usual.call(name));
   }
}
