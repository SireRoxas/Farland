package farland;

import stilllife.ftfbridge.FarGround;

public final class Warm {
   private static final ThreadLocal<Boolean> MINE = ThreadLocal.withInitial(() -> Thread.currentThread().getName().startsWith("farland-"));

   private Warm() {
   }

   public static boolean under(int cx, int cz, float blocks) {
      return Woods.fast && MINE.get() && FarGround.snow(cx, cz) < -blocks;
   }
}
