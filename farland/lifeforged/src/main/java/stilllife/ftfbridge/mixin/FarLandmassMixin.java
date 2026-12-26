package stilllife.ftfbridge.mixin;

import java.lang.ref.WeakReference;
import java.util.Map;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Every column of far land asks for this one entry: threads that draw together stood in line at the map's lock. */
@Mixin(targets = "stilllife.ftfbridge.Landmasses", remap = false)
abstract class FarLandmassMixin {
   @Unique
   private static volatile Object[] stilllife$last;

   @Redirect(method = "of", at = @At(value = "INVOKE", target = "Ljava/util/Map;get(Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
   private static Object stilllife$get(Map<Object, Object> map, Object continent) {
      Object[] last = stilllife$last;
      if (last != null && ((WeakReference<?>)last[0]).get() == continent) {
         return ((WeakReference<?>)last[1]).get();
      }

      Object found = map.get(continent);
      if (found != null) {
         stilllife$last = new Object[]{new WeakReference<>(continent), new WeakReference<>(found)};
      }

      return found;
   }

   @Redirect(method = "of", at = @At(value = "INVOKE", target = "Ljava/util/Map;put(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"), require = 0)
   private static Object stilllife$put(Map<Object, Object> map, Object continent, Object made) {
      Object old = map.put(continent, made);
      stilllife$last = null;
      return old;
   }
}
