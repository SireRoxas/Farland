package stilllife.ftfbridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Which sprite covers a point of an atlas: a grid over the atlas, so a lookup checks a few sprites instead of all. */
public final class FarSprites {
   private static final int N = 256;
   private static volatile FarSprites last;
   private final Map<?, TextureAtlasSprite> sprites;
   private final TextureAtlasSprite[][] cells = new TextureAtlasSprite[N * N][];

   private FarSprites(Map<?, TextureAtlasSprite> sprites) {
      this.sprites = sprites;
      List<TextureAtlasSprite>[] lists = new List[N * N];

      // in the map's order: the first match wins, as in a plain search
      for (TextureAtlasSprite s : sprites.values()) {
         for (int y = cell(s.getV0()); y <= cell(s.getV1()); y++) {
            for (int x = cell(s.getU0()); x <= cell(s.getU1()); x++) {
               int i = y * N + x;
               if (lists[i] == null) {
                  lists[i] = new ArrayList<>(2);
               }

               lists[i].add(s);
            }
         }
      }

      for (int i = 0; i < lists.length; i++) {
         this.cells[i] = lists[i] == null ? new TextureAtlasSprite[0] : lists[i].toArray(new TextureAtlasSprite[0]);
      }
   }

   private static int cell(float f) {
      return Math.max(0, Math.min(N - 1, (int)Math.floor(f * N)));
   }

   public static TextureAtlasSprite at(TextureAtlas atlas, float u, float v) {
      Map<?, TextureAtlasSprite> now = atlas.texturesByName;
      FarSprites g = last;
      if (g == null || g.sprites != now) {
         last = g = new FarSprites(now);
      }

      return g.find(u, v);
   }

   private TextureAtlasSprite find(float u, float v) {
      for (TextureAtlasSprite s : this.cells[cell(v) * N + cell(u)]) {
         if (u >= s.getU0() && u <= s.getU1() && v >= s.getV0() && v <= s.getV1()) {
            return s;
         }
      }

      return null;
   }
}
