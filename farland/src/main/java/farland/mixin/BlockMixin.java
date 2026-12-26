package farland.mixin;

import farland.Numbered;
import net.minecraft.world.level.block.Block;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Block.class)
abstract class BlockMixin implements Numbered {
   @Unique
   private final int farland$number = Numbered.NEXT.getAndIncrement();

   @Override
   public int farland$number() {
      return this.farland$number;
   }
}
