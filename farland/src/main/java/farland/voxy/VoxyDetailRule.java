package farland.voxy;

import farland.Farland;
import java.lang.reflect.Field;
import me.cortex.voxy.client.config.VoxyConfig;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;

public record VoxyDetailRule(int[] reach, int[] shown) {
   private static final double SPLIT = Math.sqrt(2.8);
   private static final double DEFAULT_SECTION_RENDER_DISTANCE = 16.0;
   private static final double DEFAULT_SUBDIVISION_SIZE = 64.0;
   private static final int[] MIN_NEAR_REACH = new int[]{512, 1024, 2048, 4096, 4096};
   private static volatile boolean fieldsResolved;
   @Nullable
   private static volatile Field sectionRenderDistanceField;
   @Nullable
   private static volatile Field subDivisionSizeField;

   public static VoxyDetailRule current(Minecraft mc, FarConfig config) {
      VoxyConfig voxyCfg = VoxyConfig.CONFIG;
      double sectionRenderDistance = Math.max(1.0, readNumericField(voxyCfg, true, 16.0));
      double subDivisionSize = Math.max(1.0, readNumericField(voxyCfg, false, 64.0));
      int windowHeight = Math.max(1, mc.getWindow().getHeight());
      int fov = Math.max(10, (Integer)mc.options.fov().get());
      VoxyDetailRule rule = compute(sectionRenderDistance, subDivisionSize, windowHeight, fov, config.finestLevel, config.detail, config.reaches());
      if (config.distance <= 0) {
         return rule;
      } else {
         double more = (double)config.distance / sectionRenderDistance;
         int[] reach = (int[])rule.reach.clone();

         for (int lvl = 0; lvl < reach.length; lvl++) {
            reach[lvl] = more < 1.0 ? Math.min(reach[lvl], config.distance * 512) : (int)((double)reach[lvl] * more);
         }

         return new VoxyDetailRule(reach, rule.shown);
      }
   }

   private static double readNumericField(@Nullable VoxyConfig cfg, boolean renderDistance, double fallback) {
      if (cfg == null) {
         return fallback;
      } else {
         if (!fieldsResolved) {
            resolveFields(cfg.getClass());
         }

         Field field = renderDistance ? sectionRenderDistanceField : subDivisionSizeField;
         if (field == null) {
            return fallback;
         } else {
            try {
               if (field.get(cfg) instanceof Number num) {
                  double d = num.doubleValue();
                  if (Double.isFinite(d) && d > 0.0) {
                     return d;
                  }
               }
            } catch (RuntimeException | IllegalAccessException var9) {
               Farland.LOG.warn("[farland] Failed reading VoxyConfig.{}: {}", field.getName(), var9.toString());
            }

            return fallback;
         }
      }
   }

   private static synchronized void resolveFields(Class<?> configClass) {
      if (!fieldsResolved) {
         sectionRenderDistanceField = findField(configClass, "sectionRenderDistance");
         subDivisionSizeField = findField(configClass, "subDivisionSize");
         fieldsResolved = true;
      }
   }

   @Nullable
   private static Field findField(Class<?> cls, String name) {
      try {
         Field field = cls.getField(name);
         field.setAccessible(true);
         return field;
      } catch (NoSuchFieldException var5) {
         try {
            Field fieldx = cls.getDeclaredField(name);
            fieldx.setAccessible(true);
            return fieldx;
         } catch (NoSuchFieldException var4) {
            Farland.LOG.warn("[farland] VoxyConfig field '{}' not found; using default.", name);
            return null;
         }
      }
   }

   static double[] splits(Minecraft mc, FarConfig config, float up) {
      double subDivisionSize = Math.max(1.0, readNumericField(VoxyConfig.CONFIG, false, 64.0));
      double focal = (double)Math.max(1, mc.getWindow().getHeight()) / 2.0 * (double)up;
      double[] out = new double[6];
      out[5] = focal / 3.5;

      for (int lvl = config.finestLevel; lvl < 4; lvl++) {
         out[lvl] = SPLIT * (double)(32 << lvl + 1) * focal / subDivisionSize * (double)config.detail * config.reaches()[lvl];
      }

      return out;
   }

   static int seen(FarConfig config, int lvl, int percent) {
      Minecraft mc = Minecraft.getInstance();
      double size = Math.max(1.0, readNumericField(VoxyConfig.CONFIG, false, 64.0));
      double focal = (double)Math.max(1, mc.getWindow().getHeight())
         / 2.0
         / Math.tan(Math.toRadians((double)Math.max(10, (Integer)mc.options.fov().get())) / 2.0);
      return (int)(SPLIT * (double)(32 << lvl + 1) * focal / size * (double)percent / 100.0);
   }

   public static VoxyDetailRule compute(
      double sectionRenderDistance, double subDivisionSize, int windowHeight, int fovDegrees, int finestLevel, float detail, double[] more
   ) {
      int maxLvl = 4;
      int renderReach = (int)Math.max(32.0, sectionRenderDistance * (double)(32 << maxLvl));
      double focal = (double)windowHeight / 2.0 / Math.tan(Math.toRadians((double)fovDegrees) / 2.0);
      int[] reach = new int[maxLvl + 1];
      reach[maxLvl] = renderReach;
      int clampedFinest = Math.max(0, Math.min(finestLevel, maxLvl));

      for (int lvl = maxLvl - 1; lvl >= clampedFinest; lvl--) {
         int parentSide = 32 << lvl + 1;
         double split = SPLIT * (double)parentSide * focal / Math.max(1.0, subDivisionSize) * (double)detail * more[lvl];
         int floorReach = Math.min(renderReach, (int)Math.round((double)((float)MIN_NEAR_REACH[lvl] * detail) * more[lvl]));
         reach[lvl] = Math.min(renderReach, Math.max(floorReach, (int)split));
      }

      return new VoxyDetailRule(reach, (int[])reach.clone());
   }
}
