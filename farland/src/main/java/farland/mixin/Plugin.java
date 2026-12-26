package farland.mixin;

import java.util.List;
import java.util.Set;
import net.neoforged.fml.loading.LoadingModList;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

public final class Plugin implements IMixinConfigPlugin {
   @Override
   public boolean shouldApplyMixin(String target, String mixin) {
      if (!mixin.contains("Voxy")) {
         return true;
      }

      var voxy = LoadingModList.get().getModFileById("voxy");
      return voxy != null && (!mixin.contains("Edges") && !mixin.contains("Curve") && !mixin.contains("Near") && !mixin.contains("Real") || voxy.getMods().get(0).getDisplayName().contains("Neo"));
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
