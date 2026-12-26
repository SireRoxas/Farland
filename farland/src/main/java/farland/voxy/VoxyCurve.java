package farland.voxy;

import farland.Farland;
import me.cortex.voxy.client.config.VoxyConfig;
import net.minecraft.client.Minecraft;

/**
 * Neo-Voxy's world curvature bends the land only while drawing it; what is in view, and what hides what, it works out on
 * the flat world. Everything the bend brings into view from outside the flat one is missing then. These changes to its
 * shaders make it look for land where the land is drawn.
 */
public final class VoxyCurve {
	public static final int LOCATION = 60;
	private static final boolean ON = Boolean.parseBoolean(System.getProperty("farland.curve", "true"));

	static final String BEND = """
			vec3 farlandBend(vec3 p, vec2 eye, vec2 curve, float base) {
			    vec2 away = p.xz - eye;
			    float dist = length(away);
			    float beyond = dist - curve.y;
			    if (curve.x <= 0.0 || beyond <= 0.0) return p;
			    float r = max(curve.x + p.y + base, 1.0);
			    float turn = beyond / r;
			    p.y += (cos(turn) - 1.0) * r;
			    p.xz = eye + away * ((curve.y + sin(turn) * r) / dist);
			    return p;
			}
			""";

	private static final String NODES = """
			layout(location = 60) uniform vec2 farlandCurve;

			""" + BEND + """
			// the box around the bent node, and how large the bent node is on screen
			void farlandNode(vec3 base, float size) {
			    vec3 corner[8];
			    vec3 lo = vec3(1e30);
			    vec3 hi = vec3(-1e30);
			    for (int i = 0; i < 8; i++) {
			        corner[i] = farlandBend(base + size * vec3(i & 1, (i >> 1) & 1, (i >> 2) & 1), vec2(0), farlandCurve, camSubSecPos.y);
			        lo = min(lo, corner[i]);
			        hi = max(hi, corner[i]);
			    }
			    vec3 bulge = vec3(size * size / (4.0 * farlandCurve.x) + 0.5);
			    lo -= bulge;
			    hi += bulge;
			    for (int i = 0; i < 5; i++) {
			        vec4 plane = frustum.planes[i];
			        if (dot(plane.xyz, mix(hi, lo, lessThan(plane.xyz, vec3(0)))) < -plane.w) {
			            _frustumCulled = true;
			            return;
			        }
			    }
			    _frustumCulled = false;
			    vec2 on[8];
			    vec3 from = vec3(1e30);
			    vec3 to = vec3(-1e30);
			    for (int i = 0; i < 8; i++) {
			        vec4 box = MVP * vec4(mix(lo, hi, vec3(i & 1, (i >> 1) & 1, (i >> 2) & 1)), 1);
			        vec4 c = MVP * vec4(corner[i], 1);
			        if (min(box.w, c.w) <= 0.0001) {
			            _screenSize = minSSS + 1.0;
			            _minBB = vec3(0);
			            _maxBB = vec3(1);
			            return;
			        }
			        vec3 s = NDC2SCREEN(box.xyz / box.w);
			        from = min(from, s);
			        to = max(to, s);
			        on[i] = NDC2SCREEN(c.xyz / c.w).xy;
			    }
			    vec2 a = on[1] - on[0];
			    vec2 b = on[2] - on[0];
			    vec2 c = on[4] - on[0];
			    vec2 d = on[6] - on[7];
			    vec2 e = on[5] - on[7];
			    vec2 f = on[3] - on[7];
			    _screenSize = 0.5 * (crossMag(a, b) + crossMag(a, c) + crossMag(c, b) + crossMag(d, e) + crossMag(d, f) + crossMag(f, e));
			    #ifdef TAA
			    from.xy += getTAA() * 0.5;
			    to.xy += getTAA() * 0.5;
			    #endif
			    _minBB = clamp(from, vec3(0), vec3(1));
			    _maxBB = clamp(to, vec3(0), vec3(1));
			}

			""";

	private VoxyCurve() {
	}

	public static String change(String name, String source) {
		if (name.endsWith("lod/gl46/quads.frag")) {
			// what lies over a tile's edge is left out by Voxy, or has another block's picture: pinholes and black dots
			source = or(source, replace(name, source, "void main() {", "layout(location = 3) in vec2 farlandPlace;\nlayout(location = 4) in flat uint farlandLevel;\n" + VoxyReal.SHARED + """
					// a coarse tile of which only a part is drawn as real blocks: that part would be there twice
					bool farlandReal() {
					    if (farlandLevel == 0u) return false;
					    ivec2 at = ivec2(floor(farlandPlace)) + baseSectionPos.xz - farlandFrom.xy;
					    if (any(lessThan(at, ivec2(0))) || any(greaterThanEqual(at, ivec2(64)))) return false;
					    uint bit = uint(at.x + at.y * 64);
					    return (farlandTiles[bit >> 7u][(bit >> 5u) & 3u] & (1u << (bit & 31u))) != 0u;
					}

					void main() {
					    if (farlandReal()) {
					        discard;
					        return;
					    }"""));
			source = or(source, replace(name, source, "vec2 localUV = modf(uv, tile);", """
					#ifdef USE_NV_BARRY
					    vec2 localUV = modf(uv, tile);
					    #else
					    vec2 localUV = modf(clamp(uv, vec2(0.0005), vec2((interData.x>>8)&0xFu, (interData.x>>12)&0xFu) + 0.9995), tile);
					    #endif"""));
			// from high up a pixel is as wide as a block: water's pattern and the pixels' make squares. It becomes one colour before that
			// (the atlas' smallest picture of a block is still two by two: what is even is made here)
			source = or(source, replace(name, source, "        colour = clearTintMaskFromColour(colour);", """
					        colour = clearTintMaskFromColour(colour);
					        #ifdef TRANSLUCENT
					        float farlandEven = smoothstep(0.25, 0.6, max(length(dFdx(uv)), length(dFdy(uv))));
					        if (farlandEven > 0.0) {
					            vec2 farlandCell = 1.0 / (vec2(3.0, 2.0) * 256.0);
					            vec2 farlandBase = getBaseUV();
					            vec4 farlandMean = vec4(0.0);
					            for (int i = 0; i < 4; i++) {
					                farlandMean += clearTintMaskFromColour(textureLod(blockModelAtlas, farlandBase + farlandCell * (vec2(i & 1, i >> 1) * 0.5 + 0.25), 3.0));
					            }
					            colour = mix(colour, farlandMean * 0.25, farlandEven);
					        }
					        // the game's own water is this much darker, by day and night
					        if (((interData.w >> 11u) & 1u) == 1u) colour.rgb *= 0.9;
					        #endif"""));
		}
		if (name.endsWith("lod/gl46/quads.frag") && !Boolean.getBoolean("farland.debug") && Boolean.parseBoolean(System.getProperty("farland.ring", "true"))) {
			// within the circle the game draws the land: but only the chunks that it has already
			String to = replace(name, source, "void main() {", """
					bool farlandThere() {
					    #ifdef CHUNK_MASK_HALF_RES
					    ivec2 at = ivec2(gl_FragCoord.xy) >> 1;
					    #else
					    ivec2 at = ivec2(gl_FragCoord.xy);
					    #endif
					    return DEPTH_SCALAR_COMPARE(gl_FragCoord.z, texelFetch(depthTex, at, 0).r);
					}

					void main() {""");
			return to == null ? source : or(source, replace(name, to, "            && boundaryDistanceSquared < lodBoundaryFadeStart * lodBoundaryFadeStart) {",
					"            && boundaryDistanceSquared < lodBoundaryFadeStart * lodBoundaryFadeStart\n            && farlandThere()) {"));
		}
		if (name.endsWith("lod/gl46/quads.frag") && Boolean.getBoolean("farland.debug")) {
			return source.replace("    outColour = colour;", """
					    #ifdef TRANSLUCENT
					    outColour = vec4(0.0, 0.2, 0.4, 0.3) + (((interData.x>>4)&7u) != 1u ? vec4(1, 1, 1, 0.5) : vec4(0));
					    #else
					    { uint fc = (interData.x>>4)&7u; uint lv = (interData.w>>3)&7u; outColour = vec4(fc == 1u ? 0.0 : 1.0, float(lv) / 4.0, (interData.y >> 24) < 60u ? 1.0 : 0.0, colour.a); }
					    #endif""");
		}
		if (name.endsWith("lod/gl46/quads3.vert")) {
			// the sea of every level of detail lies where the real one does
			source = source.replace("lodLevel > 0u && modelUsesFluidDatum(model)", "lodLevel > 0u && modelIsFluid(model) && !modelIsLava(model)");
			String to = replace(name, source, "void main() {", "layout(location = 3) out vec2 farlandPlace;\nlayout(location = 4) out flat uint farlandLevel;\n" + VoxyReal.LEAVE_OUT + "void main() {");
			return to == null ? source : or(source, replace(name, to, "    uint cornerId = gl_VertexID&3;", """
					    // far away a tile's edge and the next one's are not rounded to the same pixel: they overlap by a small part of one
					    // (not water: twice water is a bright line)
					    #ifdef USE_NV_BARRY
					    #elif !defined(TRANSLUCENT)
					    if (quad.quadSizeAddin != vec2(0)) {
					        // (zoomed in a pixel is that much smaller, and so is the part)
					        float farlandZoom = max(length(vec3(MVP[0][1], MVP[1][1], MVP[2][1])), 0.5);
					        float farlandMore = min(distance(quad.basePoint, cameraSubPos) * 0.00004 / farlandZoom, 0.25);
					        quad.basePoint -= swizzelDataAxis(quad.axis, vec3(farlandMore, farlandMore, 0));
					        quad.quadSizeAddin += 2.0 * farlandMore / quad.lodScale;
					        quad.uvCorner -= farlandMore / quad.lodScale;
					    }
					    #else
					    // water ends on the very same line as the next water: neither a gap nor twice
					    vec3 farlandAt = round(quad.basePoint);
					    quad.basePoint = mix(quad.basePoint, farlandAt, lessThan(abs(quad.basePoint - farlandAt), vec3(0.002)));
					    vec2 farlandSize = round(quad.quadSizeAddin);
					    quad.quadSizeAddin = mix(quad.quadSizeAddin, farlandSize, lessThan(abs(quad.quadSizeAddin - farlandSize), vec2(0.0005)));
					    // where a long edge meets the corners of shorter ones a pixel between them can stay empty, a black dot: over
					    // the edge by less than a hundredth of a pixel, as seen on the screen
					    if (quad.quadSizeAddin != vec2(0)) {
					        vec4 farlandC = MVP * vec4(quad.basePoint, 1.0);
					        if (farlandC.w > 1.0) {
					            vec4 farlandU = MVP * vec4(swizzelDataAxis(quad.axis, vec3(1, 0, 0)), 0.0);
					            vec4 farlandV = MVP * vec4(swizzelDataAxis(quad.axis, vec3(0, 1, 0)), 0.0);
					            vec2 du = (farlandU.xy * farlandC.w - farlandC.xy * farlandU.w) / (farlandC.w * farlandC.w);
					            vec2 dv = (farlandV.xy * farlandC.w - farlandC.xy * farlandV.w) / (farlandC.w * farlandC.w);
					            float farlandWide = max(abs(du.x * dv.y - du.y * dv.x), 1e-12);
					            vec2 farlandMore = min(vec2(length(dv), length(du)) * 0.0000015 / farlandWide, vec2(0.05));
					            quad.basePoint -= swizzelDataAxis(quad.axis, vec3(farlandMore, 0));
					            quad.quadSizeAddin += 2.0 * farlandMore / quad.lodScale;
					            quad.uvCorner -= farlandMore / quad.lodScale;
					        }
					    }
					    #endif
					    if (farlandLeftOut(pos)) quad.quadSizeAddin = vec2(0);
					    uint cornerId = gl_VertexID&3;
					    farlandLevel = getLoDLevel(pos);
					    farlandPlace = getQuadCornerPoint(quad, cornerId).xz / 32.0;"""));
		}
		if (!ON) {
			return source;
		}
		if (name.endsWith("lod/hierarchical/traversal_dev.comp")) {
			String to = replace(name, source, "UnpackedNode node22;", NODES + "UnpackedNode node22;");
			return to == null ? source : or(source, replace(name, to, "    _frustumCulled = outsideFrustum(frustum, basePos, float(32<<node.lodLevel));", """
					    if (farlandCurve.x > 0.0) {
					        farlandNode(basePos, float(32<<node.lodLevel));
					        return;
					    }
					    _frustumCulled = outsideFrustum(frustum, basePos, float(32<<node.lodLevel));"""));
		}
		if (name.endsWith("lod/gl46/cull/raster.vert")) {
			String to = replace(name, source, "void main() {", BEND + "\nvoid main() {");
			return to == null ? source : or(source, replace(name, to, "    gl_Position = MVP * vec4(vec3(pos)+offset*(1<<detail),1);", """
					    vec3 farlandAt = vec3(pos)+offset*(1<<detail);
					    if (worldCurveData.x > 0.0) {
					        float reach = float(max(size.x, size.z) << detail);
					        farlandAt += (vec3(gl_VertexID&1, (gl_VertexID>>2)&1, (gl_VertexID>>1)&1)*2.0-1.0) * (reach * reach / (4.0 * worldCurveData.x) + 0.5);
					        farlandAt = farlandBend(farlandAt, cameraSubPos.xz, worldCurveData, 0.0);
					    }
					    gl_Position = MVP * vec4(farlandAt,1);"""));
		}
		if (name.endsWith("lod/gl46/cmdgen.comp")) {
			// land that lies higher than the eye on the flat world can lie under it on the bent one
			return or(source, replace(name, source, "(relative.y<1 ))<<1", "(relative.y<1 || worldCurveData.x > 0.0))<<1"));
		}
		return source;
	}

	private static String or(String source, String changed) {
		return changed == null ? source : changed;
	}

	private static String replace(String name, String source, String what, String with) {
		if (!source.contains(what)) {
			Farland.LOG.warn("[farland] {} is another one than expected: world curvature stays as Voxy has it", name);
			return null;
		}
		return source.replace(what, with);
	}

	/** Radius of the bend and where it begins, as Voxy hands them to its own shaders; radius 0 is a flat world. */
	public static float radius() {
		int ratio = VoxyConfig.CONFIG.earthCurveRatio;
		return ratio < 50 ? 0.0F : 6371000.0F / ratio;
	}

	public static float start() {
		return Math.max(Minecraft.getInstance().options.getEffectiveRenderDistance() * 16.0F - 16.0F, 16.0F);
	}

	public static void upload() {
		if (ON) {
			org.lwjgl.opengl.GL20.glUniform2f(LOCATION, radius(), start());
		}
	}
}
