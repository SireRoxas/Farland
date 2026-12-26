package farland.mixin;

import me.cortex.voxy.client.core.rendering.building.RenderDataFactory;
import me.cortex.voxy.common.world.WorldEngine;
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.other.Mapper;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Neo-Voxy: where a finer ring of far land ends, the next tile is not there at that level, or empty, only a coarser one is. Water goes on
 * over that edge: drawn as if it ended there, every ring shows as a bright band with cracks.
 */
@Mixin(value = RenderDataFactory.class, remap = false)
abstract class VoxyEdgesMixin {
   @Shadow
   @Final
   private WorldEngine world;
   @Shadow
   @Final
   private long[] neighboringFaces;
   @Shadow
   private long[] horizontalHalo;
   @Unique
   private long farland$last;
   @Unique
   private boolean farland$fluid;

   @Unique
   private boolean farland$fluid(long id) {
      if (Mapper.isAir(id)) {
         return false;
      }

      if (id != this.farland$last) {
         this.farland$last = id;
         this.farland$fluid = !this.world.getMapper().getBlockStateFromBlockId(Mapper.getBlockId(id)).getFluidState().isEmpty();
      }

      return this.farland$fluid;
   }

   @Inject(method = "acquireNeighborData", at = @At("RETURN"), cancellable = true, require = 0)
   private void farland$waterGoesOn(WorldSection section, int wanted, CallbackInfoReturnable<Integer> cir) {
      int missing = cir.getReturnValueI();
      int left = missing;
      for (int side = 0; side < 6; side++) {
         if (side == 2 || side == 3 || (wanted & 1 << side) == 0) {
            continue;
         }

         // what is not drawn yet can be there as a tile of nothing
         boolean nothing = true;
         for (int i = 0; nothing && i < 1024; i++) {
            nothing = Mapper.isAir(this.neighboringFaces[side * 1024 + i]);
         }

         if (!nothing) {
            continue;
         }

         for (int y = 0; y < 32; y++) {
            for (int i = 0; i < 32; i++) {
               int own = side < 2 ? i << 5 | (side == 1 ? 31 : 0) : i | (side == 5 ? 992 : 0);
               long id = section.get(own | y << 10);
               if (this.farland$fluid(id)) {
                  this.neighboringFaces[side * 1024 + (y << 5 | i)] = id;
               }
            }
         }

         left &= ~(1 << side);
      }

      if (left != missing) {
         cir.setReturnValue(left);
      }

      this.farland$walls(section, wanted);
   }

   @Unique
   private byte[] farland$shut = new byte[1024];

   @Unique
   private boolean farland$shut(long id) {
      if (Mapper.isAir(id)) {
         return false;
      }

      int block = Mapper.getBlockId(id);
      if (block >= this.farland$shut.length) {
         this.farland$shut = java.util.Arrays.copyOf(this.farland$shut, block * 2);
      }

      byte known = this.farland$shut[block];
      if (known == 0) {
         known = this.farland$shut[block] = (byte)(this.world.getMapper().getBlockStateFromBlockId(block)
            .isSolidRender(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, net.minecraft.core.BlockPos.ZERO) ? 2 : 1);
      }

      return known == 2;
   }

   /**
    * The next tile can be drawn finer or coarser than this one, and its ground lie a little lower then: the sky shows through
    * the gap. So the ground goes down for some blocks at the edge of every tile, whatever is beside it.
    */
   @Unique
   private void farland$walls(WorldSection section, int wanted) {
      int deep = section.lvl == 0 ? 14 : section.lvl == 1 ? 9 : 6;
      for (int side = 0; side < 6; side++) {
         if (side == 2 || side == 3 || (wanted & 1 << side) == 0) {
            continue;
         }

         for (int i = 0; i < 32; i++) {
            int own = side < 2 ? i << 5 | (side == 1 ? 31 : 0) : i | (side == 5 ? 992 : 0);
            // from what lies on top, if that is known
            int left = (wanted & 8) != 0 && !this.farland$shut(this.neighboringFaces[3 * 1024 + own]) ? deep : 0;
            int light = left > 0 ? Mapper.getLightId(this.neighboringFaces[3 * 1024 + own]) : 0;
            for (int y = 31; y >= 0; y--) {
               long id = section.get(own | y << 10);
               int at = side * 1024 + (y << 5 | i);
               long beside = this.neighboringFaces[at];
               int below = 63 - ((section.y << 5 | y) + 1 << section.lvl);
               if (below >= 0 && Mapper.isAir(beside) && this.farland$fluid(id)) {
                  // the sea has no sides, whatever the next tile has there
                  this.neighboringFaces[at] = id;
                  beside = id;
               }

               if (!this.farland$shut(id)) {
                  left = deep;
                  light = Mapper.getLightId(id);
                  // leaves too: beside leaves they have no side
                  if (!Mapper.isAir(id) && !this.farland$fluid(id) && (beside == 0L || !Mapper.isAir(beside))) {
                     this.neighboringFaces[at] = Mapper.airWithLight(Math.max(light, 9));
                  }
               } else if (left > 0 && this.farland$shut(beside)) {
                  this.neighboringFaces[at] = Mapper.airWithLight(light);
               } else if (beside == 0L) {
                  // nothing there at all is not darkness, but the bottom of the sea is
                  this.neighboringFaces[at] = Mapper.airWithLight(left > 0 ? light : below >= 0 ? Math.max(0, 13 - below) : 13);
               }

               if (this.farland$shut(id)) {
                  left--;
               }
            }
         }
      }
   }

   @Inject(method = "prepareHorizontalHalo", at = @At("RETURN"), require = 0)
   private void farland$haloGoesOn(WorldSection section, boolean above, int radius, CallbackInfo ci) {
      for (int dz = -1; dz <= 1; dz++) {
         for (int dx = -1; dx <= 1; dx++) {
            if (dx == 0 && dz == 0) {
               continue;
            }

            boolean nothing = true;
            int bx = dx < 0 ? -1 : dx > 0 ? 32 : 0;
            int bz = dz < 0 ? -1 : dz > 0 ? 32 : 0;
            for (int y = 0; nothing && y < 32; y++) {
               for (int i = 0; nothing && i < (dx != 0 && dz != 0 ? 1 : 32); i++) {
                  int x = dx == 0 ? i : bx;
                  int z = dz == 0 ? i : bz;
                  nothing = Mapper.isAir(this.horizontalHalo[x + 7 + (z + 7) * 46 + y * 2116]);
               }
            }

            if (!nothing || radius == 0) {
               continue;
            }

            for (int z = dz < 0 ? -radius : dz > 0 ? 32 : 0, zEnd = dz < 0 ? 0 : dz > 0 ? 32 + radius : 32; z < zEnd; z++) {
               for (int x = dx < 0 ? -radius : dx > 0 ? 32 : 0, xEnd = dx < 0 ? 0 : dx > 0 ? 32 + radius : 32; x < xEnd; x++) {
                  int own = Math.clamp(x, 0, 31) | Math.clamp(z, 0, 31) << 5;
                  for (int y = 0; y < 32; y++) {
                     this.horizontalHalo[x + 7 + (z + 7) * 46 + y * 2116] = section.get(own | y << 10);
                  }
               }
            }
         }
      }
   }
}
