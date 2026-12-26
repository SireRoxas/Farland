package farland.mixin;

import farland.Alone;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(ProtoChunk.class)
abstract class ProtoChunkMixin implements Alone.Ground {
   @Unique
   private volatile Alone.Bare farland$bare;

   @Override
   public Alone.Bare farland$bare() {
      Alone.Bare b = this.farland$bare;
      if (b == null) {
         synchronized (this) {
            b = this.farland$bare;
            if (b == null) {
               this.farland$bare = b = new Alone.Bare();
            }
         }
      }

      return b;
   }
}
