package farland.voxy;

import farland.Farland;
import me.cortex.voxy.client.core.gl.shader.ShaderLoader;

/** What Farland changes in the shaders of the usual Voxy. Those of Neo-Voxy are others: see VoxyCurve. */
final class VoxyShaders {
   private static final String REAL =
      """
      layout(binding = 21, std140) uniform FarlandReal {
          ivec4 farlandFrom;
          uvec4 farlandSolid[32];
          uvec4 farlandClear[32];
          float farlandSeaY;
      };
      #ifdef TRANSLUCENT
      #define farlandTiles farlandClear
      #else
      #define farlandTiles farlandSolid
      #endif
      bool farlandAt(ivec2 at) {
          uint bit = uint(at.x + at.y * 64);
          return (farlandTiles[bit >> 7u][(bit >> 5u) & 3u] & (1u << (bit & 31u))) != 0u;
      }

      """;
   private static final String MAIN = "void main() {";
   private static final String CORNER = "    uint cornerId = gl_VertexID&3;";
   private static final String UV = "    vec2 uv2 = modf(uv, tile)*(1.0/(vec2(3.0,2.0)*256.0));";
   /** Roxy draws coarse land lower, by as much as its blocks are larger. */
   private static final String LOWERED = "-vec3(0.0, lodScale-1.0, 0.0)";
   private static final String DESCEND = "bool shouldDecend() {";
   private static final String VERTEX = "voxy:lod/gl46/quads3.vert";
   private static final String FRAGMENT = "voxy:lod/gl46/quads.frag";
   /** Both halves are changed or none: one hands the place of a pixel to the other. 0: not known yet. */
   private static int fits;

   private VoxyShaders() {
   }

   private static boolean once(String source, String what) {
      int at = source.indexOf(what);
      return at >= 0 && source.indexOf(what, at + 1) < 0;
   }

   /** Whether what is left out where real blocks are drawn can be left out here. If not, no real blocks are drawn. */
   static synchronized boolean fits() {
      if (fits == 0) {
         fits = 1; // (parse comes back here)
         String vertex = ShaderLoader.parse(VERTEX);
         String fragment = ShaderLoader.parse(FRAGMENT);
         if (!vertex.contains("farlandPlace") || !fragment.contains("farlandPlace")) {
            fits = 2;
            Farland.LOG.warn("[farland] Voxy's shaders are others than expected: no real blocks are drawn far away");
         } else {
            Farland.LOG.info("[farland] Voxy's shaders leave room for real blocks");
         }
      }
      return fits == 1;
   }

   static String change(String name, String source, boolean reach) {
      if (name.endsWith("lod/gl46/quads.frag") && once(source, MAIN) && once(source, UV)) {
         if (!fits()) {
            return source;
         }
         return source.replace(
            MAIN,
            "layout(location = 3) in vec2 farlandPlace;\nlayout(location = 4) in flat uint farlandLevel;\nlayout(location = 5) in flat vec4 farlandEdge;\nlayout(location = 8) in flat mat3 farlandHome;\n"
               + REAL
               + """
               // a coarse tile of which only a part is drawn as real blocks: that part would be there twice
               bool farlandReal() {
                   if (farlandLevel == 0u) return false;
                   ivec2 at = ivec2(floor(farlandPlace)) + baseSectionPos.xz - farlandFrom.xy;
                   if (any(lessThan(at, ivec2(0))) || any(greaterThanEqual(at, ivec2(64)))) return false;
                   return farlandAt(at);
               }

               void main() {
               #ifdef TRANSLUCENT
                   // water goes on past its edge here (see the other half): what lies beyond it is left out pixel by pixel
                   if (farlandEdge.z > farlandEdge.x) {
                       vec3 farlandSpot = farlandHome * vec3(gl_FragCoord.xy / vec2(farlandFrom.zw) * 2.0 - 1.0, 1.0);
                       vec2 farlandOn = farlandSpot.xy / farlandSpot.z;
                       if (any(lessThan(farlandOn, farlandEdge.xy)) || any(greaterThanEqual(farlandOn, farlandEdge.zw))) {
                           discard;
                           return;
                       }
                   }
               #endif
                   if (farlandReal()) {
                       discard;
                       return;
                   }
               """
         ).replace(
            UV,
            """
            #ifdef USE_NV_BARRY
                vec2 uv2 = modf(uv, tile)*(1.0/(vec2(3.0,2.0)*256.0));
            #else
                // (what goes past the edge has the colour of the edge)
                vec2 uv2 = modf(clamp(uv, vec2(0.0005), vec2((interData.x>>8)&0xFu, (interData.x>>12)&0xFu) + 0.9995), tile)*(1.0/(vec2(3.0,2.0)*256.0));
            #endif
            """
         );
      }
      if (name.endsWith("lod/gl46/quads3.vert") && once(source, MAIN) && once(source, CORNER)) {
         if (!fits()) {
            return source;
         }
         return source.replace(
               MAIN,
               "layout(location = 3) out vec2 farlandPlace;\nlayout(location = 4) out flat uint farlandLevel;\nlayout(location = 5) out flat vec4 farlandEdge;\nlayout(location = 8) out flat mat3 farlandHome;\n"
                  + REAL
                  + """
                  bool farlandLeftOut(uvec2 at) {
                      uint lvl = getLoDLevel(at);
                      if (lvl > 2u) return false;
                      ivec2 from = (getLoDPosition(at).xz << lvl) - farlandFrom.xy;
                      int size = 1 << lvl;
                      if (any(lessThan(from, ivec2(0))) || any(greaterThan(from + size, ivec2(64)))) return false;
                      for (int z = 0; z < size; z++) {
                          for (int x = 0; x < size; x++) {
                              if (!farlandAt(from + ivec2(x, z))) return false;
                          }
                      }
                      return true;
                  }

                  void main() {
                  """
            )
            .replace(
               CORNER,
               // Farland's coarse land is made to stand where Voxy itself puts it. Lowered, there was a step wherever one level of detail
               // ends and the next begins, 7 or 8 blocks at the farthest: a line across the sea
               (source.contains(LOWERED) ? "    quad.basePoint.y += quad.lodScale - 1.0;\n" : "")
                  + """
                   farlandEdge = vec4(0.0);
                   farlandHome = mat3(1.0);
               #ifndef USE_NV_BARRY
               #ifndef TRANSLUCENT
                   // far away a tile's edge and the next one's are not rounded to the same pixel: they overlap by a small part of one
                   if (quad.quadSizeAddin != vec2(0)) {
                       float farlandZoom = max(length(vec3(MVP[0][1], MVP[1][1], MVP[2][1])), 0.5);
                       float farlandMore = min(distance(quad.basePoint, cameraSubPos) * 0.00004 / farlandZoom, 0.25);
                       quad.basePoint -= swizzelDataAxis(quad.axis, vec3(farlandMore, farlandMore, 0));
                       quad.quadSizeAddin += 2.0 * farlandMore / quad.lodScale;
                       quad.uvCorner -= farlandMore / quad.lodScale;
                   }
               #else
                   // twice water is a bright line and none a dark one: each ends on the very same line as the next, is drawn past it, and the
                   // other half leaves out what is too much. For that it goes from the screen back to the place on the water, that is level
                   if (quad.quadSizeAddin != vec2(0)) {
                       // a coarse block of water ends as far below its top as a small one, for its size: where one level of detail ends and the
                       // next begins the sea would have a step. A block with the surface of the sea in it has it at its true height
                       // (water is known by its top at 57/64: glass and ice end with the block)
                       if (quad.axis == 0u && farlandFrom.z > 0 && getLoDLevel(pos) > 0u) {
                           float farlandCell = quad.basePoint.y / quad.lodScale;
                           float farlandTrue = farlandSeaY - float(baseSectionPos.y * 32);
                           if (abs(fract(farlandCell) - 0.890625) < 0.03 && floor(farlandTrue / quad.lodScale) == floor(farlandCell)) {
                               quad.basePoint.y = farlandTrue;
                           }
                       }
                       vec3 farlandAt = round(quad.basePoint);
                       quad.basePoint = mix(quad.basePoint, farlandAt, lessThan(abs(quad.basePoint - farlandAt), vec3(0.002)));
                       vec2 farlandSize = round(quad.quadSizeAddin);
                       quad.quadSizeAddin = mix(quad.quadSizeAddin, farlandSize, lessThan(abs(quad.quadSizeAddin - farlandSize), vec2(0.0005)));
                       bool farlandSea = quad.axis == 0u && farlandFrom.z > 0;
                       if (farlandSea) {
                           farlandEdge = vec4(quad.basePoint.xz, quad.basePoint.xz + quad.quadSizeAddin * quad.lodScale);
                           vec4 farlandDown = MVP[1] * (round(quad.basePoint.y * 32.0) / 32.0) + MVP[3];
                           farlandHome = inverse(mat3(MVP[0].xyw, MVP[2].xyw, farlandDown.xyw));
                       }
                       vec4 farlandC = MVP * vec4(quad.basePoint, 1.0);
                       if (farlandC.w > 1.0) {
                           vec4 farlandU = MVP * vec4(swizzelDataAxis(quad.axis, vec3(1, 0, 0)), 0.0);
                           vec4 farlandV = MVP * vec4(swizzelDataAxis(quad.axis, vec3(0, 1, 0)), 0.0);
                           vec2 du = (farlandU.xy * farlandC.w - farlandC.xy * farlandU.w) / (farlandC.w * farlandC.w);
                           vec2 dv = (farlandV.xy * farlandC.w - farlandC.xy * farlandV.w) / (farlandC.w * farlandC.w);
                           float farlandWide = max(abs(du.x * dv.y - du.y * dv.x), 1e-12);
                           vec2 farlandMore = min(vec2(length(dv), length(du)) * (farlandSea ? 0.0008 : 0.0000015) / farlandWide,
                               vec2(farlandSea ? 2.0 * quad.lodScale : 0.05));
                           quad.basePoint -= swizzelDataAxis(quad.axis, vec3(farlandMore, 0));
                           quad.quadSizeAddin += 2.0 * farlandMore / quad.lodScale;
                           quad.uvCorner -= farlandMore / quad.lodScale;
                       }
                   }
               #endif
               #endif
                   uint cornerId = gl_VertexID&3;
                   if (farlandLeftOut(pos)) quad.quadSizeAddin = vec2(0);
                   farlandLevel = getLoDLevel(pos);
                   farlandPlace = (quad.basePoint + swizzelDataAxis(quad.axis,
                       vec3(quad.quadSizeAddin * vec2((cornerId >> 1) & 1u, cornerId & 1u) * quad.lodScale, 0))).xz / 32.0;
               """
            );
      }
      if (reach && name.endsWith("lod/hierarchical/traversal_dev.comp") && once(source, DESCEND)) {
         return source.replace(
            DESCEND,
            """
            // how many times larger than it is a node counts, by its level less one: the sliders for more detail
            layout(location = 61) uniform vec4 farlandReach;
            bool shouldDecend() {
                // (minSSS + 1: right at the camera)
                if (node22.lodLevel > 0 && node22.lodLevel < 5 && _screenSize != minSSS + 1.0) _screenSize *= farlandReach[node22.lodLevel - 1];
            """
         );
      }
      return source;
   }
}
