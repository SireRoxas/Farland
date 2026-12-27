package farland.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;

@Pseudo
@Mixin(
   targets = {"com.faboslav.featurify.common.Featurify"},
   remap = false
)
abstract class FeaturifyMixin {
   @Unique
   private static final ConcurrentHashMap<String, ResourceLocation> farland$known = new ConcurrentHashMap<>();

   @WrapMethod(
      method = {"makeNamespacedId"},
      require = 0
   )
   private static ResourceLocation farland$once(String name, Operation<ResourceLocation> original) {
      ResourceLocation id = farland$known.get(name);
      if (id == null) {
         id = (ResourceLocation)original.call(new Object[]{name});
         if (farland$known.size() < 20000) {
            farland$known.put(name, id);
         }
      }

      return id;
   }
}
