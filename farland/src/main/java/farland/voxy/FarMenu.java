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

/** Farland's own page in Sodium's video settings. */
@ConfigEntryPointForge("farland")
public final class FarMenu implements ConfigEntryPoint {
	private static boolean again;

	@Override
	public void registerConfigLate(ConfigBuilder b) {
		if (!VoxyBridge.isVoxyPresent()) {
			return;
		}
		b.registerModOptions("farland")
				.setNonTintedIcon(ResourceLocation.fromNamespaceAndPath("farland", "icon.png"))
				.setColorTheme(b.createColorTheme().setBaseThemeRGB(0x8FB4FF))
				.addPage(b.createOptionPage().setName(Component.translatable("farland.options"))
						.addOptionGroup(b.createOptionGroup()
								.addOption(flag(b, "enabled", true, OptionImpact.VARIES, c -> c.enabled, (c, v) -> c.enabled = v))
								.addOption(b.createIntegerOption(id("distance"))
										.setName(name("distance")).setTooltip(tip("distance"))
										.setRange(0, 128, 4).setDefaultValue(0).setImpact(OptionImpact.HIGH)
										.setValueFormatter(v -> v == 0 ? Component.translatable("farland.options.distance.same") : Component.translatable("farland.options.distance.chunks", v * 32))
										.setStorageHandler(FarMenu::saved)
										.setBinding(set((FarConfig c, Integer v) -> c.distance = v), () -> VoxyBackend.config().distance))
								.addOption(b.createIntegerOption(id("threads"))
										.setName(name("threads")).setTooltip(tip("threads"))
										.setRange(0, 16, 1).setDefaultValue(0).setImpact(OptionImpact.HIGH)
										.setValueFormatter(v -> v == 0 ? Component.translatable("farland.options.threads.auto") : Component.literal(Integer.toString(v)))
										.setStorageHandler(FarMenu::saved)
										.setBinding(set((FarConfig c, Integer v) -> c.threads = v), () -> VoxyBackend.config().threads)))
						.addOptionGroup(b.createOptionGroup()
								.addOption(flag(b, "caves", true, OptionImpact.LOW, c -> c.caves, (c, v) -> c.caves = v))
								.addOption(flag(b, "trees", true, OptionImpact.HIGH, c -> c.trees, (c, v) -> c.trees = v))));
	}

	private interface Change<V> {
		void to(FarConfig config, V value);
	}

	private static OptionBuilder flag(ConfigBuilder b, String key, boolean is, OptionImpact impact, Function<FarConfig, Boolean> get, Change<Boolean> set) {
		return b.createBooleanOption(id(key)).setName(name(key)).setTooltip(tip(key)).setDefaultValue(is).setImpact(impact)
				.setStorageHandler(FarMenu::saved).setBinding(set(set), () -> get.apply(VoxyBackend.config()));
	}

	private static <V> Consumer<V> set(Change<V> change) {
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
}
