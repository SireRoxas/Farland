package farland.mixin;

import farland.voxy.VoxyBridge;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class GameMixin {
   @Inject(method = "tick()V", at = @At("TAIL"), require = 1)
   private void farland$tick(CallbackInfo ci) {
      VoxyBridge.onClientTick((Minecraft)(Object)this);
   }

   /** Before the world stops: Farland has it in use. */
   @Inject(method = "disconnect(Lnet/minecraft/client/gui/screens/Screen;Z)V", at = @At("HEAD"), require = 1)
   private void farland$leave(CallbackInfo ci) {
      VoxyBridge.onDisconnect();
   }
}
