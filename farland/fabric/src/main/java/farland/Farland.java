package farland;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import farland.voxy.VoxyBridge;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Voxy's distant land straight from the seed, for FreeTerraForged worlds with Still Life and Lifeforged. This is Fabric's way in. */
public final class Farland implements ClientModInitializer {
   public static final Logger LOG = LoggerFactory.getLogger("farland");

   /** The rest that has to be told, ticks, the view and leaving a world, comes from the mixins of this folder. */
   @Override
   public void onInitializeClient() {
      ClientCommandRegistrationCallback.EVENT.register((commands, context) -> commands.register(literal("farland")
         .executes(c -> say(c.getSource(), VoxyBridge.status()))
         .then(literal("redo").executes(c -> say(c.getSource(), VoxyBridge.regen())))
         .then(literal("on").executes(c -> say(c.getSource(), VoxyBridge.setEnabled(true))))
         .then(literal("off").executes(c -> say(c.getSource(), VoxyBridge.setEnabled(false))))));
   }

   private static LiteralArgumentBuilder<FabricClientCommandSource> literal(String name) {
      return LiteralArgumentBuilder.literal(name);
   }

   private static int say(FabricClientCommandSource to, String what) {
      to.sendFeedback(Component.literal(what));
      return 1;
   }
}
