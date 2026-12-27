package farland;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import farland.mixin.AtlasMixin;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

/** What only the mod loader knows. This is Fabric's; NeoForge's is in the main sources, and everything else is the same for both. */
public final class Loader {
   private Loader() {
   }

   public static Path config() {
      return FabricLoader.getInstance().getConfigDir();
   }

   /** All mods and their versions but Farland itself: with others the land may look different. */
   public static List<String> mods() {
      return FabricLoader.getInstance().getAllMods().stream().map(m -> m.getMetadata()).filter(m -> !m.getId().equals("farland"))
         .map(m -> m.getId() + m.getVersion().getFriendlyString()).toList();
   }

   /** What a mod calls itself, or null if it is not there. Known before the game starts. */
   public static String name(String mod) {
      return FabricLoader.getInstance().getModContainer(mod).map(m -> m.getMetadata().getName()).orElse(null);
   }

   /** Draws a block into the layer it is in: here each has one only. */
   public static void draw(
      BlockRenderDispatcher blocks, BlockState state, BlockPos pos, BlockAndTintGetter in, PoseStack pose, RandomSource random, Function<RenderType, VertexConsumer> to
   ) {
      random.setSeed(state.getSeed(pos));
      blocks.renderBatched(state, pos, in, pose, to.apply(ItemBlockRenderTypes.getChunkRenderType(state)), true, random);
   }

   public static Collection<TextureAtlasSprite> sprites(TextureAtlas atlas) {
      return ((AtlasMixin)atlas).farland$sprites().values();
   }
}
