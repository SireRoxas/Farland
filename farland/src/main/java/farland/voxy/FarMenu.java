package farland.voxy;

import java.util.function.Consumer;
import java.util.function.Function;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPoint;
import net.caffeinemc.mods.sodium.api.config.ConfigEntryPointForge;
import net.caffeinemc.mods.sodium.api.config.option.OptionImpact;
import net.caffeinemc.mods.sodium.api.config.structure.ConfigBuilder;
import net.caffeinemc.mods.sodium.api.config.structure.OptionBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

@ConfigEntryPointForge("farland")
public final class FarMenu implements ConfigEntryPoint {
   private static boolean again;

   public void registerConfigLate(ConfigBuilder b) {
      if (VoxyBridge.isVoxyPresent()) {
         b.registerModOptions("farland")
            .setNonTintedIcon(ResourceLocation.fromNamespaceAndPath("farland", "icon.png"))
            .setColorTheme(b.createColorTheme().setBaseThemeRGB(9417983))
            .addPage(
               b.createOptionPage()
                  .setName(Component.translatable("farland.options"))
                  .addOptionGroup(
                     b.createOptionGroup()
                        .addOption(flag(b, "enabled", true, OptionImpact.VARIES, c -> c.enabled, (c, v) -> c.enabled = v))
                        .addOption(
                           b.createIntegerOption(id("distance"))
                              .setName(name("distance"))
                              .setTooltip(tip("distance"))
                              .setRange(0, 128, 4)
                              .setDefaultValue(0)
                              .setImpact(OptionImpact.HIGH)
                              .setValueFormatter(
                                 v -> v == 0
                                       ? Component.translatable("farland.options.distance.same")
                                       : Component.translatable("farland.options.distance.chunks", new Object[]{v * 32})
                              )
                              .setStorageHandler(FarMenu::saved)
                              .setBinding(set((c, v) -> c.distance = v), () -> VoxyBackend.config().distance)
                        )
                        .addOption(
                           b.createIntegerOption(id("threads"))
                              .setName(name("threads"))
                              .setTooltip(tip("threads"))
                              .setRange(0, 16, 1)
                              .setDefaultValue(0)
                              .setImpact(OptionImpact.HIGH)
                              .setValueFormatter(v -> v == 0 ? Component.translatable("farland.options.threads.auto") : Component.literal(Integer.toString(v)))
                              .setStorageHandler(FarMenu::saved)
                              .setBinding(set((c, v) -> c.threads = v), () -> VoxyBackend.config().threads)
                        )
                  )
                  .addOptionGroup(b.createOptionGroup().addOption(reach(b, 0)).addOption(reach(b, 1)).addOption(reach(b, 2)).addOption(reach(b, 3)))
                  .addOptionGroup(
                     b.createOptionGroup()
                        .addOption(flag(b, "caves", true, OptionImpact.LOW, c -> c.caves, (c, v) -> c.caves = v))
                        .addOption(flag(b, "trees", true, OptionImpact.HIGH, c -> c.trees, (c, v) -> c.trees = v))
                        .addOption(
                           b.createIntegerOption(id("borders"))
                              .setName(name("borders"))
                              .setTooltip(tip("borders"))
                              .setRange(0, 32, 2)
                              .setDefaultValue(8)
                              .setImpact(OptionImpact.LOW)
                              .setValueFormatter(
                                 v -> v == 0
                                       ? Component.translatable("farland.options.borders.off")
                                       : Component.translatable("farland.options.borders.blocks", new Object[]{v})
                              )
                              .setStorageHandler(FarMenu::saved)
                              .setBinding(set((c, v) -> c.biomeBlend = v), () -> VoxyBackend.config().biomeBlend)
                        )
                  )
            );
      }
   }

   private static OptionBuilder reach(ConfigBuilder b, int lvl) {
      return b.createIntegerOption(id("reach" + lvl))
         .setName(name("reach" + lvl))
         .setTooltip(tip("reach"))
         .setRange(25, 400, 25)
         .setDefaultValue(100)
         .setImpact(OptionImpact.HIGH)
         .setValueFormatter(v -> Component.translatable("farland.options.reach.value", new Object[]{v, VoxyDetailRule.seen(VoxyBackend.config(), lvl, v) / 16}))
         .setStorageHandler(FarMenu::saved)
         .setBinding(set((c, v) -> c.reach[lvl] = v), () -> VoxyBackend.config().reach[lvl]);
   }

   private static OptionBuilder flag(
      ConfigBuilder b, String key, boolean is, OptionImpact impact, Function<FarConfig, Boolean> get, FarMenu.Change<Boolean> set
   ) {
      return b.createBooleanOption(id(key))
         .setName(name(key))
         .setTooltip(tip(key))
         .setDefaultValue(is)
         .setImpact(impact)
         .setStorageHandler(FarMenu::saved)
         .setBinding(set(set), () -> get.apply(VoxyBackend.config()));
   }

   private static <V> Consumer<V> set(FarMenu.Change<V> change) {
      return v -> {
         change.to(VoxyBackend.config(), v);
         again = true;
      };
   }

   private static void saved() {
      if (again) {
         again = false;
         VoxyBackend.restart();
      }
   }

   private static ResourceLocation id(String key) {
      return ResourceLocation.fromNamespaceAndPath("farland", key);
   }

   private static Component name(String key) {
      return Component.translatable("farland.options." + key);
   }

   private static Component tip(String key) {
      return Component.translatable("farland.options." + key + ".tooltip");
   }

   private interface Change<V> {
      void to(FarConfig var1, V var2);
   }
}
