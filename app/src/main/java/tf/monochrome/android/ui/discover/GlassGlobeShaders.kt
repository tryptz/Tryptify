package tf.monochrome.android.ui.discover

/**
 * The glass globe's shaders, GLSL ES 3.00.
 *
 * `tools/globe_shader/check.js` reads them out of this file, compiles them and
 * draws the globe with the real mesh. Run it after changing one.
 *
 * Everything is in view space: the unit sphere, x right, y up, z toward the
 * viewer, who is far enough away that every line of sight is (0, 0, 1). It is
 * [GlobeLandClip]'s projection, so taps and names land where this draws.
 */
internal object GlassGlobeShaders {

    private const val HEAD = """#version 300 es
precision highp float;
uniform mat3 uRot;     // the unspun globe to view space
uniform vec2 uHalf;    // half the picture, in globe radii
uniform float uPx;     // a pixel, in globe radii
uniform float uTop;    // the radius the land's top is at
uniform vec3 uAcc;     // the album's accent
uniform vec3 uBase;    // the page behind the globe
uniform vec3 uInk;     // text on that page
uniform float uLight;  // 1 on a light theme
"""

    private const val GLASS = """
uniform sampler2D uMask, uCities;
uniform float uBlur, uLand, uLit, uGlow, uGlowWidth;
uniform int uTaps;
out vec4 o;
vec2 place(vec3 p) { return vec2(atan(p.x, p.z) / 6.2831853 + 0.5, 0.5 - asin(clamp(p.y, -1.0, 1.0)) / 3.1415927); }
float grain(vec2 p) { vec3 q = fract(vec3(p.xyx) * 0.1031); q += dot(q, q.yzx + 33.33); return fract((q.x + q.y) * q.z); }
// Light on a dark page adds up; on a light page colour is laid over.
vec3 lay(vec3 c, vec3 colour, float k) { return uLight > 0.5 ? mix(c, colour, clamp(k * 0.8, 0.0, 0.9)) : c + colour * k; }
// A room to reflect: a soft box up on the left and a tall lamp on the right.
vec3 studio(vec3 d, float k) {
    float box = smoothstep(0.12 + k, -k - 0.001, abs(d.x + 0.52) - 0.16) * smoothstep(0.12 + k, -k - 0.001, abs(d.y - 0.55) - 0.2);
    float lamp = smoothstep(0.06 + k, -k - 0.001, abs(d.x - 0.8) - 0.05) * smoothstep(0.25 + k, -k - 0.001, abs(d.y + 0.05) - 0.45);
    if (uLight > 0.5) return vec3(1.3 * box + 0.9 * lamp);
    return vec3(1.7) * box + mix(vec3(1.0), uAcc, 0.7) * lamp * 1.1
        + mix(uAcc * 0.10, vec3(0.16, 0.15, 0.2), d.y * 0.5 + 0.5) * (0.6 + 0.4 * d.z);
}
// What is seen through the ball at q. The line of sight bends in, crosses the
// ball and meets the far side, which is averaged over a disc of radius w there:
// the wider, the frostier. The disc is turned per pixel, so few taps leave no rings.
vec3 through(vec3 q, float w) {
    vec3 r = refract(vec3(0.0, 0.0, -1.0), q, 1.0 / 1.22);
    vec3 b = normalize(q - 2.0 * dot(q, r) * r);
    vec3 t = normalize(cross(vec3(0.0, 1.0, 0.001), b)), u = cross(b, t);
    float lod = clamp(log2(max(w, 0.004) * 150.0), 0.0, 6.0);
    float land = 0.0, city = 0.0, a = grain(gl_FragCoord.xy) * 6.2831853, n = float(uTaps);
    for (int i = 0; i < uTaps; i++) {
        float k = sqrt((float(i) + 0.5) / n) * w;
        a += 2.39996;
        vec2 at = place(normalize(b + (t * cos(a) + u * sin(a)) * k) * uRot);
        land += textureLod(uMask, at, lod).r;
        city += textureLod(uCities, at, 0.0).r;
    }
    land /= n;
    city /= n;
    vec3 c = uLight > 0.5 ? mix(uBase, uAcc, 0.05 + 0.05 * (1.0 - q.z))
        : mix(uBase * 0.8, uAcc * 0.16, 0.6) * (1.1 - 0.5 * q.z);
    c = lay(c, uAcc, land * 0.24 + 4.0 * land * (1.0 - land) * 0.20 + city * city * 0.9 + city * 0.12);
    vec3 e = refract(r, -b, 1.22);
    if (dot(e, e) < 0.1) e = reflect(r, -b);
    return c + studio(e, min(w * 2.0, 0.5)) * 0.22 * (1.0 - 0.6 * uLight);
}
"""

    /** The ball and the light round it, one quad over the whole picture. */
    const val BALL_VERTEX = HEAD + """
layout(location = 0) in vec2 aAt;
out vec2 vAt;
void main() { vAt = aAt * uHalf; gl_Position = vec4(aAt, 0.999, 1.0); }
"""

    const val BALL_FRAGMENT = HEAD + GLASS + """
in vec2 vAt;
void main() {
    float d = length(vAt);
    float cover = clamp((1.0 - d) / uPx + 0.5, 0.0, 1.0);
    float g = max(d - 1.0, 0.0), k = 31.0 / uGlowWidth;
    float halo = uGlow * 1.6 * (0.75 * exp(-g * k) + 0.25 * exp(-g * k * 0.28)) * (1.0 - 0.45 * uLight);
    vec4 air = vec4(uAcc, 1.0) * (1.0 - exp(-1.2 * halo));
    if (cover <= 0.0) { o = air; return; }
    vec2 s = vAt * min(1.0, 0.9995 / max(d, 0.0001));
    vec3 q = vec3(s, sqrt(max(1.0 - dot(s, s), 0.0)));
    vec3 c = through(q, uBlur * 0.13);
    float f = 0.04 + 0.96 * pow(1.0 - q.z, 5.0);
    vec3 r = reflect(vec3(0.0, 0.0, -1.0), q);
    c += studio(r, 0.0) * (f * 0.9 + 0.10);
    c = lay(c, mix(uAcc, vec3(1.0), 0.35 * (1.0 - uLight)), pow(1.0 - q.z, 3.0) * 0.55);
    o = mix(air, vec4(clamp(c, 0.0, 1.0), 1.0), cover);
}
"""

    /** The land's tops, a slab of frosted glass over the ball. */
    const val LAND_VERTEX = HEAD + """
layout(location = 0) in vec3 aAt;
out vec3 vAt;
void main() { vAt = uRot * aAt; vec3 p = vAt * uTop; gl_Position = vec4(p.xy / uHalf, -p.z * 0.5, 1.0); }
"""

    const val LAND_FRAGMENT = HEAD + GLASS + """
in vec3 vAt;
void main() {
    vec3 q = normalize(vAt);
    if (q.z < 0.0) discard;
    float k = uLand / 0.3;
    vec3 c = through(q, 0.02 + uBlur * 0.42);
    float key = max(dot(q, normalize(vec3(-0.6, 0.75, 0.75))), 0.0);
    vec3 frost = mix(mix(vec3(0.82, 0.82, 0.92), vec3(1.0), uLight), uAcc, 0.62 * uLit * (1.0 - 0.45 * uLight));
    c = uLight > 0.5 ? mix(c, frost, clamp((0.42 + 0.25 * key) * k, 0.0, 0.92)) : c * 1.15 + frost * (0.13 + 0.24 * key) * k;
    c += studio(reflect(vec3(0.0, 0.0, -1.0), q), 0.04 + uBlur * 0.35) * 0.24 * (1.0 - 0.5 * uLight);
    c += (grain(gl_FragCoord.xy + 7.0) - 0.5) * 0.02 * uBlur;
    c = lay(c, uAcc, pow(1.0 - q.z, 3.0) * 0.6);
    o = vec4(clamp(c, 0.0, 1.0), 1.0);
}
"""

    /** The slab's sides. */
    const val WALL_VERTEX = HEAD + """
layout(location = 0) in vec4 aAt;
out vec3 vAt;
out float vUp;
void main() {
    vAt = uRot * aAt.xyz;
    vUp = aAt.w;
    vec3 p = vAt * mix(1.0, uTop, aAt.w);
    gl_Position = vec4(p.xy / uHalf, -p.z * 0.5, 1.0);
}
"""

    const val WALL_FRAGMENT = HEAD + """
uniform float uLit;
in vec3 vAt;
in float vUp;
out vec4 o;
void main() {
    if (vAt.z < 0.0) discard;
    float a = 0.25 + 0.45 * vUp;
    o = vec4(mix(mix(uAcc, vec3(1.0), 0.75 - 0.5 * uLit + 0.3 * vUp), uAcc * 0.8, uLight), 1.0) * a;
}
"""

    /** Coasts and borders: each piece a quad as wide as the line, whatever the zoom. */
    const val LINE_VERTEX = HEAD + """
layout(location = 0) in vec2 aAt;
layout(location = 1) in vec3 aFrom;
layout(location = 2) in vec3 aTo;
uniform float uWidth;  // half of it, pixels
out float vZ, vSide;
void main() {
    vec3 a = uRot * aFrom, b = uRot * aTo;
    vec2 d = b.xy - a.xy;
    d = dot(d, d) > 0.0 ? normalize(d) : vec2(1.0, 0.0);
    vec3 p = mix(a, b, aAt.x * 0.5 + 0.5);
    vZ = p.z;
    vSide = aAt.y * (uWidth + 1.0);
    gl_Position = vec4((p.xy * uTop + vec2(-d.y, d.x) * vSide * uPx) / uHalf, 0.0, 1.0);
}
"""

    const val LINE_FRAGMENT = HEAD + """
uniform float uWidth, uSoft;
uniform vec4 uColour;
in float vZ, vSide;
out vec4 o;
void main() {
    if (vZ < 0.0) discard;
    float s = abs(vSide), k = s / max(uWidth, 0.01);
    float a = uSoft > 0.5 ? exp(-k * k * 3.0) : clamp(uWidth + 0.5 - s, 0.0, 1.0);
    o = vec4(uColour.rgb, 1.0) * uColour.a * a * clamp(vZ * 1.4, 0.25, 1.0);
}
"""

    /** The cities: a disc and its glow, sized in pixels as the names and taps expect. */
    const val CITY_VERTEX = HEAD + """
layout(location = 0) in vec2 aAt;
layout(location = 1) in vec4 aCity;
uniform float uCloseness;
uniform int uPicked;
out vec2 vAt;
out float vZ, vR, vOn;
void main() {
    vec3 p = uRot * aCity.xyz;
    vOn = gl_InstanceID == uPicked ? 1.0 : 0.0;
    vR = (1.6 + aCity.w * 4.4) * uCloseness * (1.0 + 0.7 * vOn);
    vZ = p.z;
    vAt = aAt * vR * 2.4;
    gl_Position = vec4((p.xy * uTop + vAt * uPx) / uHalf, 0.0, 1.0);
}
"""

    const val CITY_FRAGMENT = HEAD + """
in vec2 vAt;
in float vZ, vR, vOn;
out vec4 o;
void main() {
    if (vZ < 0.0) discard;
    float d = length(vAt);
    float disc = clamp(vR - d + 0.5, 0.0, 1.0);
    float glow = 0.38 * exp(-d * d / (vR * vR) * 1.1);
    vec3 c = mix(mix(uAcc, vec3(1.0), 0.28 * (1.0 - uLight)), mix(vec3(1.0), uInk, uLight), vOn * 0.85);
    o = vec4(mix(uAcc, c, disc), 1.0) * max(disc, glow) * clamp(vZ * 1.4, 0.25, 1.0);
}
"""
}
