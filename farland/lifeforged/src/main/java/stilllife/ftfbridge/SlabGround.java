package stilllife.ftfbridge;

import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;

/** Bottom slabs lie on the ground; they are not the ground. Snow measured from their top floats and leaves gaps. */
final class SlabGround {
   private SlabGround() {
   }

   static boolean skip(BlockState state) {
      return state.getBlock() instanceof SlabBlock && state.hasProperty(BlockStateProperties.SLAB_TYPE)
         && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.BOTTOM;
   }
}
