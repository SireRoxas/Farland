package farland;

public interface Afar {
   int ROOM = (int)Math.max(2048L, Math.min(8192L, (Runtime.getRuntime().maxMemory() >> 3) / 120000L));

   boolean warm();

   int floor();
}
