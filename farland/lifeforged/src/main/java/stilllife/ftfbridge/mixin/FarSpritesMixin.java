package stilllife.ftfbridge.mixin;

import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Optional, SeedGen Vulkanite 0.1.0: finds the texture at a point without going through the whole atlas for every quad. */
@Pseudo
@Mixin(targets = "mobius.sgvulkanite.pb72414c8.CDwMYJBEyu", remap = false)
abstract class FarSpritesMixin {
   @Inject(method = "spriteAt", at = @At("HEAD"), cancellable = true, require = 0, remap = false)
   private static void stilllife$quickSprite(TextureAtlas atlas, float u, float v, CallbackInfoReturnable<TextureAtlasSprite> cir) {
      cir.setReturnValue(stilllife.ftfbridge.FarSprites.at(atlas, u, v));
   }
}
