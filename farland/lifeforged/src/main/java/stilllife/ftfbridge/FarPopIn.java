package stilllife.ftfbridge;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import net.minecraft.world.level.ChunkPos;

/** See FarPopInMixin. Everything of SeedGen Vulkanite's is reached by name: another version of it just goes without. */
public final class FarPopIn {
   private static final boolean ON = !"false".equals(System.getProperty(StillLifeFtfBridge.MOD_ID + ".far_stays_shown"));
   private static MethodHandle shownAt;
   private static MethodHandle leftAt;
   private static MethodHandle edge;
   private static MethodHandle cameraY;
   private static MethodHandle reachY;
   private static boolean broken;

   private FarPopIn() {
   }

   public static boolean staysShown(Object session, int x, int z) {
      if (!ON || broken) {
         return false;
      }

      try {
         if (shownAt == null) {
            Class<?> mod = Class.forName("mobius.sgvulkanite.SGVulkanite", true, session.getClass().getClassLoader());
            MethodHandles.Lookup l = MethodHandles.lookup();
            edge = l.findStatic(mod, "edgeChunk", MethodType.methodType(boolean.class, int.class, int.class));
            leftAt = l.findStatic(mod, "leftAt", MethodType.methodType(long.class, long.class));
            cameraY = getter(l, session, "maskCamY");
            reachY = getter(l, session, "maskReachY");
            shownAt = l.findStatic(mod, "shownAt", MethodType.methodType(long.class, long.class));
         }

         long key = ChunkPos.asLong(x, z);
         return (long)shownAt.invokeExact(key) != Long.MIN_VALUE && (long)leftAt.invokeExact(key) == Long.MIN_VALUE
            && !(boolean)edge.invokeExact(x, z) && inReach(session);
      } catch (Throwable t) {
         broken = true;
         StillLifeFtfBridge.LOG.info("[{}] distant ground: no steady chunks with this version of SeedGen Vulkanite ({})", StillLifeFtfBridge.MOD_ID, t.toString());
         return false;
      }
   }

   private static MethodHandle getter(MethodHandles.Lookup l, Object session, String name) throws ReflectiveOperationException {
      java.lang.reflect.Field f = session.getClass().getDeclaredField(name);
      f.setAccessible(true);
      return l.unreflectGetter(f).asType(MethodType.methodType(double.class, Object.class));
   }

   private static boolean inReach(Object session) throws Throwable {
      double camera = (double)cameraY.invokeExact(session);
      return Math.abs(camera) < 1.0E7 && (double)reachY.invokeExact(session) > -1.0E7;
   }
}
