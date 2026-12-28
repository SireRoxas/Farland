package farland;

import etcodehome.freeterraforged.world.worldgen.cell.Cell;
import etcodehome.freeterraforged.world.worldgen.cell.heightmap.Heightmap;
import it.unimi.dsi.fastutil.HashCommon;
import java.util.concurrent.atomic.AtomicReferenceArray;

public final class Bare {
   private static final int KEPT = 65536;
   private static final AtomicReferenceArray<Bare.Known> CELLS = new AtomicReferenceArray<>(65536);
   /** Only while a world is open: the preview of FreeTerraForged asks for the same, and never twice. */
   public static volatile boolean on;

   private Bare() {
   }

   public static void at(Heightmap map, Cell cell, float x, float z, Runnable make) {
      if (!on) {
         make.run();
      } else {
         int slot = (int)HashCommon.mix((long)((int)x) << 32 | (long)((int)z) & 4294967295L) & 65535;
         Bare.Known k = CELLS.get(slot);
         if (k != null && k.map == map && k.x == x && k.z == z) {
            cell.copyFrom(k.cell);
         } else {
            make.run();
            Cell copy = new Cell();
            copy.copyFrom(cell);
            CELLS.set(slot, new Bare.Known(map, x, z, copy));
         }
      }
   }

   static void clear() {
      for (int i = 0; i < 65536; i++) {
         CELLS.set(i, null);
      }
   }

   private static record Known(Heightmap map, float x, float z, Cell cell) {
   }
}
