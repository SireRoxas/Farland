package farland.mixin;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import me.cortex.voxy.client.core.util.RingTracker;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Voxy takes up a few of the farthest tiles in each frame. After a jump, or when a world opens, all of the horizon waits for that, and the land
 * that is there already comes in stripes over many seconds. With a long list it takes up more of them.
 */
@Mixin(value = RingTracker.class, remap = false)
abstract class VoxyRingMixin {
   @Shadow
   @Final
   private Long2ByteOpenHashMap operations;

   @ModifyVariable(method = "process", at = @At("HEAD"), argsOnly = true, ordinal = 0, require = 0)
   private int farland$more(int inFrame) {
      return this.operations.size() < 1000 ? inFrame : Math.max(inFrame, 500);
   }
}
