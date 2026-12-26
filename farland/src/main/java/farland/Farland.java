package farland;

import farland.voxy.VoxyBridge;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Voxy's distant land straight from the seed, for FreeTerraForged worlds with Still Life and Lifeforged. */
@Mod("farland")
public final class Farland {
   public static final Logger LOG = LoggerFactory.getLogger("farland");

   public Farland(IEventBus bus) {
      if (FMLEnvironment.dist == Dist.CLIENT) {
         Client.start();
      }
   }

   private static final class Client {
      static void start() {
         NeoForge.EVENT_BUS.addListener((ClientTickEvent.Post e) -> VoxyBridge.onClientTick(Minecraft.getInstance()));
         NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.RenderLevelStageEvent e) -> {
            if (e.getStage() == net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_SKY) {
               VoxyBridge.onProjection(e.getProjectionMatrix());
            }
         });
         NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> VoxyBridge.onDisconnect());
         NeoForge.EVENT_BUS.addListener((RegisterClientCommandsEvent e) -> e.getDispatcher().register(Commands.literal("farland")
            .executes(c -> say(c.getSource(), VoxyBridge.status()))
            .then(Commands.literal("redo").executes(c -> say(c.getSource(), VoxyBridge.regen())))
            .then(Commands.literal("on").executes(c -> say(c.getSource(), VoxyBridge.setEnabled(true))))
            .then(Commands.literal("off").executes(c -> say(c.getSource(), VoxyBridge.setEnabled(false))))));
      }

      private static int say(net.minecraft.commands.CommandSourceStack to, String what) {
         to.sendSystemMessage(Component.literal(what));
         return 1;
      }
   }
}
