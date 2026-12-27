package farland;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.nio.file.Path;
import java.util.Collection;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockRenderDispatcher;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.client.model.data.ModelData;

/** What only the mod loader knows. This is NeoForge's; fabric/ has one of the same name, and everything else is the same for both. */
public final class Loader {
   private Loader() {
   }

   public static Path config() {
      return FMLPaths.CONFIGDIR.get();
   }

   /** All mods and their versions but Farland itself: with others the land may look different. */
   public static List<String> mods() {
      return ModList.get().getMods().stream().filter(m -> !m.getModId().equals("farland")).map(m -> m.getModId() + m.getVersion()).toList();
   }

   /** What a mod calls itself, or null if it is not there. Known before the game starts. */
   public static String name(String mod) {
      var file = LoadingModList.get().getModFileById(mod);
      return file == null ? null : file.getMods().get(0).getDisplayName();
   }

   /** Draws a block into the layers it is made of. */
   public static void draw(
      BlockRenderDispatcher blocks, BlockState state, BlockPos pos, BlockAndTintGetter in, PoseStack pose, RandomSource random, Function<RenderType, VertexConsumer> to
   ) {
      var model = blocks.getBlockModel(state);
      ModelData data = model.getModelData(in, pos, state, ModelData.EMPTY);
      random.setSeed(state.getSeed(pos));

      for (RenderType type : model.getRenderTypes(state, random, data)) {
         blocks.renderBatched(state, pos, in, pose, to.apply(type), true, random, data, type);
      }
   }

   public static Collection<TextureAtlasSprite> sprites(TextureAtlas atlas) {
      return atlas.getTextures().values();
   }
}
