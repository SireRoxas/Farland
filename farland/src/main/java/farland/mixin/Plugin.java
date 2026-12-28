package farland.mixin;

import java.util.List;
import java.util.Set;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class Plugin implements IMixinConfigPlugin {
   @Override
   public boolean shouldApplyMixin(String target, String mixin) {
      if (!mixin.contains("Voxy")) {
         return true;
      }

      String voxy = farland.Loader.name("voxy");
      if (voxy == null) {
         return false;
      }

      boolean neo = voxy.contains("Neo");
      // these are about things of which only one of the two Voxys has any, or has them elsewhere
      if (mixin.endsWith("VoxyEdgesMixin") || mixin.endsWith("VoxyNearMixin") || mixin.endsWith("VoxySeaMixin") || mixin.endsWith("VoxySearchMixin")) {
         return neo;
      }

      return !mixin.contains("Plain") || !neo;
   }

   @Override
   public void onLoad(String p) {
   }

   @Override
   public String getRefMapperConfig() {
      return null;
   }

   @Override
   public void acceptTargets(Set<String> mine, Set<String> others) {
   }

   @Override
   public List<String> getMixins() {
      return null;
   }

   @Override
   public void preApply(String t, ClassNode n, String m, IMixinInfo i) {
   }

   @Override
   public void postApply(String t, ClassNode n, String m, IMixinInfo i) {
   }
}
