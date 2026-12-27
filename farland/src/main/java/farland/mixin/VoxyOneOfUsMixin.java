package farland.mixin;

import farland.Farland;
import farland.voxy.FarConfig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Newer FreeTerraForged draws distant land into Voxy by itself. With both at it, each would paint over the other. */
@Pseudo
@Mixin(targets = "etcodehome.freeterraforged.client.voxy.FTFVoxyBridge", remap = false)
abstract class VoxyOneOfUsMixin {
   @Unique
   private static boolean farland$said;
   /** The settings are in a file, that is not read every tick. */
   @Unique
   private static int farland$ticks;
   @Unique
   private static boolean farland$on;

   @Inject(method = {"onClientTick", "initializeClient"}, at = @At("HEAD"), cancellable = true, require = 0)
   private static void farland$rest(CallbackInfo ci) {
      if (farland$ticks++ % 100 == 0) {
         farland$on = FarConfig.load().enabled;
      }
      if (farland$on) {
         if (!farland$said) {
            farland$said = true;
            Farland.LOG.info("[farland] FreeTerraForged's own distant land rests while Farland draws it. Turn Farland off to have it back");
         }
         ci.cancel();
      }
   }
}
