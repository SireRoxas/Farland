package stilllife.ftfbridge.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional, SeedGen Vulkanite 0.1.0: whole columns, plants and exact trees for its near tiles, as for generators it finds fast enough. */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.p14867a97.CjGlrTsrlm", remap = false)
abstract class FarDetailMixin {
   @Inject(method = "<init>", at = @At("RETURN"), require = 0, remap = false)
   private void stilllife$wholeColumns(CallbackInfo ci) {
      stilllife.ftfbridge.FarGround.wholeColumns(this);
   }

   /** Two steps of the plant run belong to the one generator this mod decorates itself, and look for it without asking. */
   @Inject(method = {"mcTVRQjGIP", "mgiouWsNfE"}, at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private void stilllife$notAlpina(CallbackInfo ci) {
      if (stilllife.ftfbridge.FarGround.ours(this)) {
         ci.cancel();
      }
   }

   /** The real plants of a chunk take real work: only the two nearest rings get them, the next one gets the learned ones. */
   @Inject(method = "mVzElRShfU", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private void stilllife$nearOnly(int x, int z, int step, CallbackInfoReturnable<Object> cir) {
      if (step > stilllife.ftfbridge.FarGround.PLANT_STEP && stilllife.ftfbridge.FarGround.ours(this) || !stilllife.ftfbridge.FarPlants.now(this, x, z, step)) {
         cir.setReturnValue(null);
      } else if (stilllife.ftfbridge.FarGround.ours(this)) {
         stilllife.ftfbridge.FarGround.whole();
      }
   }

   @Inject(method = "mjSXeNKhsJ", at = @At("HEAD"), require = 0, remap = false)
   private void stilllife$begin(@Coerce Object tile, @Coerce Object ids, @Coerce Object biomes, boolean near, CallbackInfoReturnable<Boolean> cir) {
      stilllife.ftfbridge.FarGround.begin(this, tile, near);
   }

   @Inject(method = "mjSXeNKhsJ", at = @At("RETURN"), require = 0, remap = false)
   private void stilllife$end(@Coerce Object tile, @Coerce Object ids, @Coerce Object biomes, boolean near, CallbackInfoReturnable<Boolean> cir) {
      stilllife.ftfbridge.FarGround.end();
   }

   /** Plants also change the ground they stand on (podzol, coarse dirt, moss): kept instead of dropped, as far down as a cliff's side shows. */
   @ModifyExpressionValue(
      method = "decorate(II)Lmobius/seedgen/p8a6867cc/CyGtSyQeFJ$NvHnzCybTu;",
      at = @At(value = "INVOKE", target = "Lmobius/sgvulkanite/p14867a97/CjGlrTsrlm$NUSqEwVvqz;surface(Lnet/minecraft/world/level/levelgen/Heightmap$Types;II)I", ordinal = 1),
      require = 0,
      remap = false
   )
   private int stilllife$groundToo(int surface) {
      return stilllife.ftfbridge.FarGround.ours(this) ? surface - 10 : surface;
   }

   /** A chunk's plants grow around those of the neighbours that come first, in the order real chunks are decorated in. */
   @Inject(method = "decorate(II)Lmobius/seedgen/p8a6867cc/CyGtSyQeFJ$NvHnzCybTu;", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private void stilllife$neighbours(int x, int z, CallbackInfoReturnable<Object> cir) {
      Object known = stilllife.ftfbridge.FarPlants.begin(this, x, z);
      if (known != null) {
         cir.setReturnValue(known);
      }
   }

   @Inject(method = "decorate(II)Lmobius/seedgen/p8a6867cc/CyGtSyQeFJ$NvHnzCybTu;", at = @At("RETURN"), require = 0, remap = false)
   private void stilllife$grown(int x, int z, CallbackInfoReturnable<Object> cir) {
      stilllife.ftfbridge.FarPlants.end(this, x, z, cir.getReturnValue());
   }

   @Inject(method = "remakeWith", at = @At("HEAD"), require = 0, remap = false)
   private void stilllife$remake(java.util.function.Consumer<int[]> remake, CallbackInfo ci) {
      stilllife.ftfbridge.FarPlants.remake(this, remake);
   }
}
