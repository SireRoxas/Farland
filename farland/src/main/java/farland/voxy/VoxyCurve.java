package farland.voxy;

import farland.Farland;
import net.minecraft.client.Minecraft;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

public final class VoxyCurve {
   public static final int LOCATION = 60;
   private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.curve", "true"));
   static final String BEND = "vec3 farlandBend(vec3 p, vec2 eye, vec2 curve, float base) {\n    vec2 away = p.xz - eye;\n    float dist = length(away);\n    float beyond = dist - curve.y;\n    if (curve.x <= 0.0 || beyond <= 0.0) return p;\n    float r = max(curve.x + p.y + base, 1.0);\n    float turn = beyond / r;\n    p.y += (cos(turn) - 1.0) * r;\n    p.xz = eye + away * ((curve.y + sin(turn) * r) / dist);\n    return p;\n}\n";
   private static final String NODES = "layout(location = 60) uniform vec2 farlandCurve;\n// how many times larger than it is a node counts, by its level less one\nlayout(location = 61) uniform vec4 farlandReach;\n\nvec3 farlandBend(vec3 p, vec2 eye, vec2 curve, float base) {\n    vec2 away = p.xz - eye;\n    float dist = length(away);\n    float beyond = dist - curve.y;\n    if (curve.x <= 0.0 || beyond <= 0.0) return p;\n    float r = max(curve.x + p.y + base, 1.0);\n    float turn = beyond / r;\n    p.y += (cos(turn) - 1.0) * r;\n    p.xz = eye + away * ((curve.y + sin(turn) * r) / dist);\n    return p;\n}\n// the box around the bent node, and how large the bent node is on screen\nvoid farlandNode(vec3 base, float size) {\n    vec3 corner[8];\n    vec3 lo = vec3(1e30);\n    vec3 hi = vec3(-1e30);\n    for (int i = 0; i < 8; i++) {\n        corner[i] = farlandBend(base + size * vec3(i & 1, (i >> 1) & 1, (i >> 2) & 1), vec2(0), farlandCurve, camSubSecPos.y);\n        lo = min(lo, corner[i]);\n        hi = max(hi, corner[i]);\n    }\n    vec3 bulge = vec3(size * size / (4.0 * farlandCurve.x) + 0.5);\n    lo -= bulge;\n    hi += bulge;\n    for (int i = 0; i < 5; i++) {\n        vec4 plane = frustum.planes[i];\n        if (dot(plane.xyz, mix(hi, lo, lessThan(plane.xyz, vec3(0)))) < -plane.w) {\n            _frustumCulled = true;\n            return;\n        }\n    }\n    _frustumCulled = false;\n    vec2 on[8];\n    vec3 from = vec3(1e30);\n    vec3 to = vec3(-1e30);\n    for (int i = 0; i < 8; i++) {\n        vec4 box = MVP * vec4(mix(lo, hi, vec3(i & 1, (i >> 1) & 1, (i >> 2) & 1)), 1);\n        vec4 c = MVP * vec4(corner[i], 1);\n        if (min(box.w, c.w) <= 0.0001) {\n            _screenSize = minSSS + 1.0;\n            _minBB = vec3(0);\n            _maxBB = vec3(1);\n            return;\n        }\n        vec3 s = NDC2SCREEN(box.xyz / box.w);\n        from = min(from, s);\n        to = max(to, s);\n        on[i] = NDC2SCREEN(c.xyz / c.w).xy;\n    }\n    vec2 a = on[1] - on[0];\n    vec2 b = on[2] - on[0];\n    vec2 c = on[4] - on[0];\n    vec2 d = on[6] - on[7];\n    vec2 e = on[5] - on[7];\n    vec2 f = on[3] - on[7];\n    _screenSize = 0.5 * (crossMag(a, b) + crossMag(a, c) + crossMag(c, b) + crossMag(d, e) + crossMag(d, f) + crossMag(f, e));\n    #ifdef TAA\n    from.xy += getTAA() * 0.5;\n    to.xy += getTAA() * 0.5;\n    #endif\n    _minBB = clamp(from, vec3(0), vec3(1));\n    _maxBB = clamp(to, vec3(0), vec3(1));\n}\n\n";

   private VoxyCurve() {
   }

   public static String change(String name, String source) {
      if (!Voxys.NEO) {
         return VoxyShaders.change(name, source, ON);
      }

      if (name.endsWith("lod/gl46/quads.frag")) {
         source = or(
            source,
            replace(
               name,
               source,
               "void main() {",
               "layout(location = 3) in vec2 farlandPlace;\nlayout(location = 4) in flat uint farlandLevel;\nlayout(location = 5) in flat vec4 farlandEdge;\nlayout(location = 8) in flat mat3 farlandHome;\nlayout(binding = 21, std140) uniform FarlandReal {\n    ivec4 farlandFrom;\n    uvec4 farlandSolid[32];\n    uvec4 farlandClear[32];\n};\n#ifdef TRANSLUCENT\n#define farlandTiles farlandClear\n#else\n#define farlandTiles farlandSolid\n#endif\n\n// a coarse tile of which only a part is drawn as real blocks: that part would be there twice\nbool farlandReal() {\n    if (farlandLevel == 0u) return false;\n    ivec2 at = ivec2(floor(farlandPlace)) + baseSectionPos.xz - farlandFrom.xy;\n    if (any(lessThan(at, ivec2(0))) || any(greaterThanEqual(at, ivec2(64)))) return false;\n    uint bit = uint(at.x + at.y * 64);\n    return (farlandTiles[bit >> 7u][(bit >> 5u) & 3u] & (1u << (bit & 31u))) != 0u;\n}\n\nvoid main() {\n#ifdef TRANSLUCENT\n    if (farlandEdge.z > farlandEdge.x) {\n        vec3 farlandSpot = farlandHome * vec3(gl_FragCoord.xy / vec2(farlandFrom.zw) * 2.0 - 1.0, 1.0);\n        vec2 farlandOn = farlandSpot.xy / farlandSpot.z;\n        if (any(lessThan(farlandOn, farlandEdge.xy)) || any(greaterThanEqual(farlandOn, farlandEdge.zw))) {\n            discard;\n            return;\n        }\n    }\n#endif\n    if (farlandReal()) {\n        discard;\n        return;\n    }"
            )
         );
         source = or(
            source,
            replace(
               name,
               source,
               "vec2 localUV = modf(uv, tile);",
               "#ifdef USE_NV_BARRY\n    vec2 localUV = modf(uv, tile);\n    #else\n    vec2 localUV = modf(clamp(uv, vec2(0.0005), vec2((interData.x>>8)&0xFu, (interData.x>>12)&0xFu) + 0.9995), tile);\n    #endif"
            )
         );
         source = or(
            source,
            replace(
               name,
               source,
               "        colour = clearTintMaskFromColour(colour);",
               "colour = clearTintMaskFromColour(colour);\n#ifdef TRANSLUCENT\nfloat farlandEven = smoothstep(0.25, 0.6, max(length(dFdx(uv)), length(dFdy(uv))));\nif (farlandEven > 0.0) {\n    vec2 farlandCell = 1.0 / (vec2(3.0, 2.0) * 256.0);\n    vec2 farlandBase = getBaseUV();\n    vec4 farlandMean = vec4(0.0);\n    for (int i = 0; i < 4; i++) {\n        farlandMean += clearTintMaskFromColour(textureLod(blockModelAtlas, farlandBase + farlandCell * (vec2(i & 1, i >> 1) * 0.5 + 0.25), 3.0));\n    }\n    colour = mix(colour, farlandMean * 0.25, farlandEven);\n}\n// the game's own water is this much darker, by day and night\nif (((interData.w >> 11u) & 1u) == 1u) colour.rgb *= 0.9;\n#endif"
            )
         );
      }

      if (name.endsWith("lod/gl46/quads.frag") && !Boolean.getBoolean("farland.debug") && Boolean.parseBoolean(System.getProperty("farland.ring", "true"))) {
         String to = replace(
            name,
            source,
            "void main() {",
            "bool farlandThere() {\n    #ifdef CHUNK_MASK_HALF_RES\n    ivec2 at = ivec2(gl_FragCoord.xy) >> 1;\n    #else\n    ivec2 at = ivec2(gl_FragCoord.xy);\n    #endif\n    return DEPTH_SCALAR_COMPARE(gl_FragCoord.z, texelFetch(depthTex, at, 0).r);\n}\n\nvoid main() {"
         );
         return to == null
            ? source
            : or(
               source,
               replace(
                  name,
                  to,
                  "            && boundaryDistanceSquared < lodBoundaryFadeStart * lodBoundaryFadeStart) {",
                  "            && boundaryDistanceSquared < lodBoundaryFadeStart * lodBoundaryFadeStart\n            && farlandThere()) {"
               )
            );
      } else if (name.endsWith("lod/gl46/quads.frag") && Boolean.getBoolean("farland.debug")) {
         return source.replace(
            "    outColour = colour;",
            "#ifdef TRANSLUCENT\noutColour = vec4(0.0, 0.2, 0.4, 0.3) + (((interData.x>>4)&7u) != 1u ? vec4(1, 1, 1, 0.5) : vec4(0));\n#else\n{ uint fc = (interData.x>>4)&7u; uint lv = (interData.w>>3)&7u; outColour = vec4(fc == 1u ? 0.0 : 1.0, float(lv) / 4.0, (interData.y >> 24) < 60u ? 1.0 : 0.0, colour.a); }\n#endif"
         );
      } else if (name.endsWith("lod/gl46/quads3.vert")) {
         source = source.replace("lodLevel > 0u && modelUsesFluidDatum(model)", "lodLevel > 0u && modelIsFluid(model) && !modelIsLava(model)");
         String to = replace(
            name,
            source,
            "void main() {",
            "layout(location = 3) out vec2 farlandPlace;\nlayout(location = 4) out flat uint farlandLevel;\nlayout(location = 5) out flat vec4 farlandEdge;\nlayout(location = 8) out flat mat3 farlandHome;\nlayout(binding = 21, std140) uniform FarlandReal {\n    ivec4 farlandFrom;\n    uvec4 farlandSolid[32];\n    uvec4 farlandClear[32];\n};\n#ifdef TRANSLUCENT\n#define farlandTiles farlandClear\n#else\n#define farlandTiles farlandSolid\n#endif\n\nbool farlandLeftOut(uvec2 at) {\n    uint lvl = getLoDLevel(at);\n    if (lvl > 2u) return false;\n    ivec2 from = (getLoDPosition(at).xz << lvl) - farlandFrom.xy;\n    int size = 1 << lvl;\n    if (any(lessThan(from, ivec2(0))) || any(greaterThan(from + size, ivec2(64)))) return false;\n    for (int z = 0; z < size; z++) {\n        for (int x = 0; x < size; x++) {\n            uint bit = uint(from.x + x + (from.y + z) * 64);\n            if ((farlandTiles[bit >> 7u][(bit >> 5u) & 3u] & (1u << (bit & 31u))) == 0u) return false;\n        }\n    }\n    return true;\n}\n\nvoid main() {"
         );
         return to == null
            ? source
            : or(
               source,
               replace(
                  name,
                  to,
                  "    uint cornerId = gl_VertexID&3;",
                  "vec4 farlandHold = vec4(0.0);\nfarlandHome = mat3(1.0);\n// (water has its height by itself, and where it runs down it is not level)\nfloat farlandHigh = quad.fluidShape != 0u ? quad.fluidBaseY + quad.fluidCornerHeights.x * quad.lodScale : quad.basePoint.y;\nbool farlandSea = quad.axis == 0u && worldCurveData.x <= 0.0 && farlandFrom.z > 0\n    && (quad.fluidShape == 0u || all(equal(quad.fluidCornerHeights, quad.fluidCornerHeights.xxxx)));\n// far away a tile's edge and the next one's are not rounded to the same pixel: they overlap by a small part of one\n// (not water: twice water is a bright line)\n#ifdef USE_NV_BARRY\n#elif !defined(TRANSLUCENT)\nif (quad.quadSizeAddin != vec2(0)) {\n    // (zoomed in a pixel is that much smaller, and so is the part)\n    float farlandZoom = max(length(vec3(MVP[0][1], MVP[1][1], MVP[2][1])), 0.5);\n    float farlandMore = min(distance(quad.basePoint, cameraSubPos) * 0.00004 / farlandZoom, 0.25);\n    quad.basePoint -= swizzelDataAxis(quad.axis, vec3(farlandMore, farlandMore, 0));\n    quad.quadSizeAddin += 2.0 * farlandMore / quad.lodScale;\n    quad.uvCorner -= farlandMore / quad.lodScale;\n}\n#else\n// water ends on the very same line as the next water: neither a gap nor twice\nvec3 farlandAt = round(quad.basePoint);\nquad.basePoint = mix(quad.basePoint, farlandAt, lessThan(abs(quad.basePoint - farlandAt), vec3(0.002)));\nvec2 farlandSize = round(quad.quadSizeAddin);\nquad.quadSizeAddin = mix(quad.quadSizeAddin, farlandSize, lessThan(abs(quad.quadSizeAddin - farlandSize), vec2(0.0005)));\n// a pixel at an edge can stay empty, a black dot, or be painted by both sides, a bright one, and a whole line of them where\n// one looks along the grid. So each goes well over its edge, and what lies beyond it is left out again pixel by pixel\n// (for all of one height the same: from the screen back to the place on it)\nif (farlandSea) {\n    farlandHold = vec4(quad.basePoint.xz, quad.basePoint.xz + quad.quadSizeAddin * quad.lodScale);\n    farlandHigh = round(farlandHigh * 64.0) / 64.0;\n    vec4 farlandDown = MVP[1] * farlandHigh + MVP[3];\n    farlandHome = inverse(mat3(MVP[0].xyw, MVP[2].xyw, farlandDown.xyw));\n}\nif (quad.quadSizeAddin != vec2(0)) {\n    vec4 farlandC = MVP * vec4(quad.basePoint, 1.0);\n    if (farlandC.w > 1.0) {\n        vec4 farlandU = MVP * vec4(swizzelDataAxis(quad.axis, vec3(1, 0, 0)), 0.0);\n        vec4 farlandV = MVP * vec4(swizzelDataAxis(quad.axis, vec3(0, 1, 0)), 0.0);\n        vec2 du = (farlandU.xy * farlandC.w - farlandC.xy * farlandU.w) / (farlandC.w * farlandC.w);\n        vec2 dv = (farlandV.xy * farlandC.w - farlandC.xy * farlandV.w) / (farlandC.w * farlandC.w);\n        float farlandWide = max(abs(du.x * dv.y - du.y * dv.x), 1e-12);\n        vec2 farlandMore = min(vec2(length(dv), length(du)) * (farlandSea ? 0.0008 : 0.0000015) / farlandWide, vec2(farlandSea ? 2.0 * quad.lodScale : 0.05));\n        quad.basePoint -= swizzelDataAxis(quad.axis, vec3(farlandMore, 0));\n        quad.quadSizeAddin += 2.0 * farlandMore / quad.lodScale;\n        quad.uvCorner -= farlandMore / quad.lodScale;\n    }\n}\n#endif\nif (farlandLeftOut(pos)) quad.quadSizeAddin = vec2(0);\nuint cornerId = gl_VertexID&3;\nfarlandLevel = getLoDLevel(pos);\nfarlandEdge = farlandHold;\nfarlandPlace = getQuadCornerPoint(quad, cornerId).xz / 32.0;"
               )
            );
      } else if (!ON) {
         return source;
      } else if (name.endsWith("lod/hierarchical/traversal_dev.comp")) {
         String to = replace(
            name,
            source,
            "UnpackedNode node22;",
            "layout(location = 60) uniform vec2 farlandCurve;\n// how many times larger than it is a node counts, by its level less one\nlayout(location = 61) uniform vec4 farlandReach;\n\nvec3 farlandBend(vec3 p, vec2 eye, vec2 curve, float base) {\n    vec2 away = p.xz - eye;\n    float dist = length(away);\n    float beyond = dist - curve.y;\n    if (curve.x <= 0.0 || beyond <= 0.0) return p;\n    float r = max(curve.x + p.y + base, 1.0);\n    float turn = beyond / r;\n    p.y += (cos(turn) - 1.0) * r;\n    p.xz = eye + away * ((curve.y + sin(turn) * r) / dist);\n    return p;\n}\n// the box around the bent node, and how large the bent node is on screen\nvoid farlandNode(vec3 base, float size) {\n    vec3 corner[8];\n    vec3 lo = vec3(1e30);\n    vec3 hi = vec3(-1e30);\n    for (int i = 0; i < 8; i++) {\n        corner[i] = farlandBend(base + size * vec3(i & 1, (i >> 1) & 1, (i >> 2) & 1), vec2(0), farlandCurve, camSubSecPos.y);\n        lo = min(lo, corner[i]);\n        hi = max(hi, corner[i]);\n    }\n    vec3 bulge = vec3(size * size / (4.0 * farlandCurve.x) + 0.5);\n    lo -= bulge;\n    hi += bulge;\n    for (int i = 0; i < 5; i++) {\n        vec4 plane = frustum.planes[i];\n        if (dot(plane.xyz, mix(hi, lo, lessThan(plane.xyz, vec3(0)))) < -plane.w) {\n            _frustumCulled = true;\n            return;\n        }\n    }\n    _frustumCulled = false;\n    vec2 on[8];\n    vec3 from = vec3(1e30);\n    vec3 to = vec3(-1e30);\n    for (int i = 0; i < 8; i++) {\n        vec4 box = MVP * vec4(mix(lo, hi, vec3(i & 1, (i >> 1) & 1, (i >> 2) & 1)), 1);\n        vec4 c = MVP * vec4(corner[i], 1);\n        if (min(box.w, c.w) <= 0.0001) {\n            _screenSize = minSSS + 1.0;\n            _minBB = vec3(0);\n            _maxBB = vec3(1);\n            return;\n        }\n        vec3 s = NDC2SCREEN(box.xyz / box.w);\n        from = min(from, s);\n        to = max(to, s);\n        on[i] = NDC2SCREEN(c.xyz / c.w).xy;\n    }\n    vec2 a = on[1] - on[0];\n    vec2 b = on[2] - on[0];\n    vec2 c = on[4] - on[0];\n    vec2 d = on[6] - on[7];\n    vec2 e = on[5] - on[7];\n    vec2 f = on[3] - on[7];\n    _screenSize = 0.5 * (crossMag(a, b) + crossMag(a, c) + crossMag(c, b) + crossMag(d, e) + crossMag(d, f) + crossMag(f, e));\n    #ifdef TAA\n    from.xy += getTAA() * 0.5;\n    to.xy += getTAA() * 0.5;\n    #endif\n    _minBB = clamp(from, vec3(0), vec3(1));\n    _maxBB = clamp(to, vec3(0), vec3(1));\n}\n\nUnpackedNode node22;"
         );
         to = to == null
            ? null
            : or(
               to,
               replace(
                  name,
                  to,
                  "bool shouldDecend() {",
                  "bool shouldDecend() {\n    // (minSSS + 1: right at the camera)\n    if (node22.lodLevel > 0 && node22.lodLevel < 5 && _screenSize != minSSS + 1.0) _screenSize *= farlandReach[node22.lodLevel - 1];"
               )
            );
         return to == null
            ? source
            : or(
               source,
               replace(
                  name,
                  to,
                  "    _frustumCulled = outsideFrustum(frustum, basePos, float(32<<node.lodLevel));",
                  "if (farlandCurve.x > 0.0) {\n    farlandNode(basePos, float(32<<node.lodLevel));\n    return;\n}\n_frustumCulled = outsideFrustum(frustum, basePos, float(32<<node.lodLevel));"
               )
            );
      } else if (name.endsWith("lod/gl46/cull/raster.vert")) {
         String to = replace(
            name,
            source,
            "void main() {",
            "vec3 farlandBend(vec3 p, vec2 eye, vec2 curve, float base) {\n    vec2 away = p.xz - eye;\n    float dist = length(away);\n    float beyond = dist - curve.y;\n    if (curve.x <= 0.0 || beyond <= 0.0) return p;\n    float r = max(curve.x + p.y + base, 1.0);\n    float turn = beyond / r;\n    p.y += (cos(turn) - 1.0) * r;\n    p.xz = eye + away * ((curve.y + sin(turn) * r) / dist);\n    return p;\n}\n\nvoid main() {"
         );
         return to == null
            ? source
            : or(
               source,
               replace(
                  name,
                  to,
                  "    gl_Position = MVP * vec4(vec3(pos)+offset*(1<<detail),1);",
                  "vec3 farlandAt = vec3(pos)+offset*(1<<detail);\nif (worldCurveData.x > 0.0) {\n    float reach = float(max(size.x, size.z) << detail);\n    farlandAt += (vec3(gl_VertexID&1, (gl_VertexID>>2)&1, (gl_VertexID>>1)&1)*2.0-1.0) * (reach * reach / (4.0 * worldCurveData.x) + 0.5);\n    farlandAt = farlandBend(farlandAt, cameraSubPos.xz, worldCurveData, 0.0);\n}\ngl_Position = MVP * vec4(farlandAt,1);"
               )
            );
      } else {
         return name.endsWith("lod/gl46/cmdgen.comp")
            ? or(source, replace(name, source, "(relative.y<1 ))<<1", "(relative.y<1 || worldCurveData.x > 0.0))<<1"))
            : source;
      }
   }

   private static String or(String source, String changed) {
      return changed == null ? source : changed;
   }

   private static String replace(String name, String source, String what, String with) {
      if (!source.contains(what)) {
         Farland.LOG.warn("[farland] {} is another one than expected: world curvature stays as Voxy has it", name);
         return null;
      } else {
         return source.replace(what, with);
      }
   }

   public static float radius() {
      int ratio = Voxys.curve();
      return ratio < 50 ? 0.0F : 6371000.0F / (float)ratio;
   }

   public static float start() {
      return Math.max((float)Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0F - 16.0F, 16.0F);
   }

   private static int program = -1;
   private static boolean bends;
   private static boolean reaches;

   public static void upload() {
      if (ON) {
         // (a value for which the shader has no place is an error to OpenGL each time)
         int now = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
         if (now != program) {
            program = now;
            bends = GL20.glGetUniformLocation(now, "farlandCurve") == 60;
            reaches = GL20.glGetUniformLocation(now, "farlandReach") == 61;
            Farland.LOG.info("[farland] Voxy's choice of detail: world curvature {}, more detail {}", bends ? "yes" : "no", reaches ? "yes" : "no");
         }

         if (bends) {
            GL20.glUniform2f(60, radius(), start());
         }

         if (reaches) {
            double[] more = VoxyBackend.config().reaches();
            GL20.glUniform4f(61, (float)(more[0] * more[0]), (float)(more[1] * more[1]), (float)(more[2] * more[2]), (float)(more[3] * more[3]));
         }
      }
   }
}
