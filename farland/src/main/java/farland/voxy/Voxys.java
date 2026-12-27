package farland.voxy;

import farland.Farland;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import me.cortex.voxy.client.config.VoxyConfig;
import me.cortex.voxy.common.world.WorldSection;
import me.cortex.voxy.common.world.other.Mapper;
import me.cortex.voxy.common.world.other.Mapper.BiomeEntry;

/**
 * There are two Voxys: the usual one, that Roxy brings to this game, and Neo-Voxy. What Farland asks of them and what is not the same in
 * both is here, so that the rest need not know which it is.
 */
public final class Voxys {
   /** The blocks of a section, to be read and written. Neo-Voxy keeps one of a single block without them and has to be told to lay them out. */
   private static final MethodHandle BLOCKS;
   /** The same, or nothing where Neo-Voxy has not laid them out. The usual Voxy always has them. */
   private static final MethodHandle BLOCKS_IF_THERE;
   public static final boolean NEO;
   private static final Field CURVE = field("earthCurveRatio");

   static {
      MethodHandle blocks = method("materialize");
      NEO = blocks != null;
      MethodHandle there = NEO ? method("_rawOrNull") : null;
      if (blocks == null) {
         blocks = method("_unsafeGetRawDataArray");
      }
      if (blocks == null) {
         throw new IllegalStateException("[farland] This Voxy is neither the usual one nor Neo-Voxy: Farland cannot write land into it");
      }
      BLOCKS = blocks;
      BLOCKS_IF_THERE = there == null ? blocks : there;
      Farland.LOG.info("[farland] Drawing into {}", NEO ? "Neo-Voxy" : "Voxy");
   }

   private Voxys() {
   }

   private static MethodHandle method(String name) {
      try {
         return MethodHandles.publicLookup().findVirtual(WorldSection.class, name, MethodType.methodType(long[].class));
      } catch (ReflectiveOperationException none) {
         return null;
      }
   }

   private static Field field(String name) {
      try {
         return VoxyConfig.class.getField(name);
      } catch (NoSuchFieldException none) {
         return null;
      }
   }

   public static long[] blocks(WorldSection section) {
      try {
         return (long[])BLOCKS.invokeExact(section);
      } catch (RuntimeException | Error e) {
         throw e;
      } catch (Throwable e) {
         throw new IllegalStateException(e);
      }
   }

   public static long[] blocksIfThere(WorldSection section) {
      try {
         return (long[])BLOCKS_IF_THERE.invokeExact(section);
      } catch (RuntimeException | Error e) {
         throw e;
      } catch (Throwable e) {
         throw new IllegalStateException(e);
      }
   }

   /** Neo-Voxy can bend the world, the usual one leaves it flat. */
   static int curve() {
      try {
         return CURVE == null ? 0 : CURVE.getInt(VoxyConfig.CONFIG);
      } catch (IllegalAccessException e) {
         return 0;
      }
   }

   /** All biomes by their number. Asking makes a new list each time: keep it. */
   static BiomeEntry[] biomes(Mapper mapper) {
      return mapper.getBiomeEntries();
   }
}
