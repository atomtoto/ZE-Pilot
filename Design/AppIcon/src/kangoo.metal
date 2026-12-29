#include <metal_stdlib>
using namespace metal;

struct Uniforms {
    float4 camPos, camRight, camUp, camFwd;   // camFwd.w = tan(fov/2)
    float4 keyDir;                            // direction de la lumiere principale, w = ouverture
    float4 ground;                            // teinte du rebond au sol
    float4 paint;                             // teinte carrosserie
    float4 accent;                            // couleur des phares et de l'eclair, la nuit ; w = joncs de calandre
    float2 shift;                             // decentrement de l'image
    uint width, height, frame, spp;
    float lightsOn, envAz, night, pad1;
};

// ---------------------------------------------------------------- cartes de distance
constant float2 SIDE_MIN = float2(-2.5, -0.25), SIDE_SIZE = float2(5.1, 2.4);
constant float2 FACE_MIN = float2(-1.25, -0.25), FACE_SIZE = float2(2.5, 2.8);
constexpr sampler smp(filter::linear, address::clamp_to_edge);

struct Seg { float2 a, b; };
struct Slice { uint first, count, contours, pad; };

kernel void bakeSDF(texture2d_array<float, access::write> out [[texture(0)]],
                    constant float2 *seg [[buffer(0)]], constant uint2 *contour [[buffer(1)]],
                    constant uint2 *slice [[buffer(2)]], constant float4 &dom [[buffer(3)]],
                    uint3 id [[thread_position_in_grid]]) {
    float2 p = dom.xy + dom.zw * (float2(id.xy) + 0.5) / float2(out.get_width(), out.get_height());
    float best = 1e9;
    for (uint c = slice[id.z].x; c < slice[id.z].x + slice[id.z].y; c++) {
        uint f = contour[c].x, n = contour[c].y;
        float d = 1e9, s = 1;
        for (uint i = 0, j = n - 1; i < n; j = i++) {
            float2 a = seg[f + i], b = seg[f + j], e = b - a, w = p - a;
            float2 q = w - e * clamp(dot(w, e) / dot(e, e), 0.0, 1.0);
            d = min(d, dot(q, q));
            bool3 k = bool3(p.y >= a.y, p.y < b.y, e.x * w.y > e.y * w.x);
            if (all(k) || !any(k)) s = -s;
        }
        best = min(best, s * sqrt(d));
    }
    out.write(float4(best), id.xy, id.z);
}

struct Maps { texture2d_array<float> side, face; };

static float sideMap(thread const Maps &m, int i, float x, float z) {
    return m.side.sample(smp, (float2(x, z) - SIDE_MIN) / SIDE_SIZE, i, level(0)).r;
}
static float faceMap(thread const Maps &m, int i, float y, float z) {
    return m.face.sample(smp, (float2(y, z) - FACE_MIN) / FACE_SIZE, i, level(0)).r;
}
// filtrage bicubique : normales continues sur la carrosserie
static float sideSmooth(thread const Maps &m, int i, float x, float z) {
    float2 size = float2(m.side.get_width(), m.side.get_height());
    float2 st = (float2(x, z) - SIDE_MIN) / SIDE_SIZE * size - 0.5;
    float2 f = fract(st), b = floor(st);
    float2 w0 = (1 - f) * (1 - f) * (1 - f) / 6, w1 = (4 - 6 * f * f + 3 * f * f * f) / 6;
    float2 w3 = f * f * f / 6, w2 = 1 - w0 - w1 - w3;
    float2 g0 = w0 + w1, g1 = w2 + w3;
    float2 h0 = (b - 0.5 + w1 / g0) / size, h1 = (b + 1.5 + w3 / g1) / size;
    float a = m.side.sample(smp, float2(h0.x, h0.y), i, level(0)).r, c = m.side.sample(smp, float2(h1.x, h0.y), i, level(0)).r;
    float d = m.side.sample(smp, float2(h0.x, h1.y), i, level(0)).r, e = m.side.sample(smp, float2(h1.x, h1.y), i, level(0)).r;
    return g0.y * (g0.x * a + g1.x * c) + g1.y * (g0.x * d + g1.x * e);
}

// ---------------------------------------------------------------- outils SDF
static float smax(float a, float b, float k) { float h = max(k - abs(a - b), 0.0f) / k; return max(a, b) + h * h * k * 0.25f; }
static float smin(float a, float b, float k) { return -smax(-a, -b, k); }
static float box3(float3 p, float3 b, float r) { float3 q = abs(p) - b + r; return length(max(q, 0.0f)) + min(max(q.x, max(q.y, q.z)), 0.0f) - r; }
static float ellipsoid(float3 p, float3 r) { float k0 = length(p / r), k1 = length(p / (r * r)); return k0 * (k0 - 1) / k1; }
static float capsule(float3 p, float3 a, float3 b, float r) { float3 pa = p - a, ba = b - a; return length(pa - ba * clamp(dot(pa, ba) / dot(ba, ba), 0.0f, 1.0f)) - r; }
static float groove(float d, float w) { return smoothstep(w, w * 0.35f, abs(d)); }

// caisse legerement raccourcie et roues agrandies : silhouette plus compacte, plus lisible en petit
constant float SX = 0.93, AXLE = 1.3485, TYRE_R = 0.345, HUB_Z = 0.340, ARCH_R = 0.398;

static float frontU(float3 p) { return -(p.x - 1.95f) * 0.643f + (p.y - 0.70f) * 0.766f; }
static float rearU(float3 p) { return (p.x + 1.98f) * 0.7071f + (p.y - 0.80f) * 0.7071f; }

// plaque avant, vierge
static float plateBox(float3 p) { float2 e = abs(float2(p.y, p.z - 0.490f)) - float2(0.245f, 0.056f) + 0.014f; return length(max(e, 0.0f)) + min(max(e.x, e.y), 0.0f) - 0.014f; }

// reflecteur en D : contour du phare retreci, ferme vers l'exterieur par un grand arc
static float lampD(float head, float u, float z) { return smax(head + 0.021f, length(float2(u + 0.135f, z - 0.846f)) - 0.205f, 0.035f); }

// jonc clair entre phare et ecusson
static float trimLine(float3 p) {
    float t = clamp((p.y - 0.15f) / 0.36f, 0.0f, 1.0f);
    float c = mix(0.792f, 0.836f, 1 - (1 - t) * (1 - t));
    return max(abs(p.z - c) - mix(0.0045f, 0.0105f, t), 0.150f - p.y);
}

// Montant de pare-brise : courbe 3D posee sur l'arete de la carrosserie. Le pare-brise et la vitre laterale
// sont decoupes de part et d'autre, a distance constante : le montant garde la meme largeur du bas en haut.
constant float PILLAR = 0.041;     // demi-largeur
static float pillarSide(float3 p) { // distance signee : positive cote pare-brise, negative cote porte
    const float3 a = float3(1.060f, 0.800f, 1.160f), b = float3(0.808f, 0.766f, 1.430f), c = float3(0.420f, 0.676f, 1.660f);
    float best = 1e9f; float3 near = a, prev = mix(mix(a, b, -0.25f), mix(b, c, -0.25f), -0.25f);
    for (int i = 1; i <= 12; i++) {
        float t = -0.25f + 1.55f * float(i) / 12.0f;
        float3 cur = mix(mix(a, b, t), mix(b, c, t), t), e = cur - prev;
        float3 q = prev + e * clamp(dot(p - prev, e) / dot(e, e), 0.0f, 1.0f);
        float d = length(p - q);
        if (d < best) { best = d; near = q; }
        prev = cur;
    }
    return (p.x - near.x) - (p.y - near.y) > 0 ? best : -best;
}
static float windshield(float3 p) {
    float y2 = p.y * p.y;
    float d = smax(1.208f + 0.045f * y2 - p.z, p.z - (1.728f - 0.095f * y2), 0.02f);
    return smax(d, PILLAR - pillarSide(p), 0.085f);
}
static float doorGlass(float3 p) {
    float low = mix(1.085f, 1.160f, smoothstep(0.10f, 1.05f, p.x)) - p.z, high = p.z - (1.672f - 0.10f * (p.x - 0.1f) * (p.x - 0.1f));
    float rear = 0.060f + 0.10f * (p.z - 1.10f) - p.x;
    return smax(smax(smax(low, high, 0.05f), rear, 0.10f), PILLAR + pillarSide(p), 0.085f);
}

// noir du pare-chocs arriere : angles + bande, raccordes par un conge
static float rearBlack(thread const Maps &m, float3 q, float3 p) {
    return smin(faceMap(m, 9, rearU(p), p.z), p.x < -1.93f ? faceMap(m, 6, q.y, p.z) : 1.0f, 0.05f);
}

static float archR(float3 p) { return length(float2((abs(p.x) - AXLE) * SX, p.z - HUB_Z)); }

static float halfWidth(float3 p, float r) {
    float t = clamp((p.z - 0.98f) / 0.82f, 0.0f, 1.2f);
    float w = 0.868f - 0.205f * pow(t, 1.6f);
    float lo = max(0.52f - p.z, 0.0f) / 0.3f;  w -= 0.026f * lo * lo;
    float fr = max(p.x - 0.95f, 0.0f) / 1.25f; w -= 0.105f * pow(fr, 3.0f);
    float re = max(-0.8f - p.x, 0.0f) / 1.25f; w -= 0.040f * re * re;
    w += 0.026f * smoothstep(0.72f, 0.46f, r) * mix(1.0f, 0.0f, smoothstep(1.35f, 1.95f, p.x));
    return w;
}

// carrosserie sans details ; p.y >= 0
static float bodyBase(thread const Maps &m, float3 p) {
    float r = archR(p);
    float yy = p.y / 0.85f, y2 = yy * yy;
    float xs = p.x + smoothstep(0.1f, 1.3f, p.x) * (0.120f * y2 + 0.060f * y2 * y2) - smoothstep(-0.8f, -1.9f, p.x) * 0.035f * y2;
    float zs = p.z + 0.035f * y2 * smoothstep(0.95f, 1.25f, p.z);
    float d1 = sideSmooth(m, 0, xs, zs);
    float d2 = (p.y - halfWidth(p, r)) * 0.96f;
    float k = mix(0.20f, 0.15f, smoothstep(1.0f, 1.5f, p.z));
    k = mix(k, 0.24f, smoothstep(0.9f, 1.7f, p.x) * smoothstep(0.5f, 0.8f, p.z));
    k = mix(k, 0.11f, smoothstep(-1.3f, -1.9f, p.x));
    k = mix(k, mix(0.06f, 0.22f, smoothstep(1.2f, 1.7f, abs(p.x))), smoothstep(0.50f, 0.28f, p.z));
    return smax(d1, d2, k);
}

struct Res { float d; int part; };   // 0 caisse 1 pneu 2 enjoliveur 3 retroviseur

// p en coordonnees caisse. Uniquement les traits qui signent le modele : vitres, flanc, phares, bandeau, feux.
static float bodyDetail(thread const Maps &m, float3 q, float d) {
    float3 p = float3(q.x, abs(q.y), q.z);
    if (abs(d) < 0.06f) {
        if (p.y > 0.60f) {
            if (p.x > 0.0f) d += 0.006f * smoothstep(0.004f, -0.010f, doorGlass(p));
            d += 0.013f * smoothstep(0.020f, -0.045f, sideMap(m, 1, p.x, p.z)) * smoothstep(1.735f, 1.690f, p.z);
        }
        if (p.x > 0.15f && p.x < 1.45f && p.z > 1.15f) d += 0.006f * smoothstep(0.004f, -0.010f, windshield(p));
        if (p.x > 1.35f) {
            float head = faceMap(m, 0, frontU(p), p.z), band = faceMap(m, 1, p.y, p.z);
            d += 0.007f * groove(head, 0.008f) - 0.006f * smoothstep(0.0f, -0.030f, head);
            float crest = faceMap(m, 8, q.y, p.z);
            if (head > 0) d += 0.006f * smoothstep(0.003f, -0.010f, band) * smoothstep(-0.006f, 0.004f, crest);
            d -= 0.018f * smoothstep(0.004f, -0.030f, crest);
            d += 0.012f * smoothstep(0.004f, -0.012f, faceMap(m, 2, p.y, p.z));
            d -= 0.010f * smoothstep(0.004f, -0.004f, plateBox(p));
        }
        if (p.x < -1.6f) {
            float tail = faceMap(m, 3, rearU(p), p.z), onRear = smoothstep(-1.86f, -1.90f, p.x);
            d += 0.006f * smoothstep(0.004f, -0.010f, faceMap(m, 5, q.y, p.z)) * onRear;
            d += 0.010f * groove(q.y, 0.010f) * onRear * smoothstep(0.60f, 0.62f, p.z) * smoothstep(1.76f, 1.74f, p.z);
            d += 0.006f * groove(tail, 0.007f) - 0.010f * smoothstep(0.0f, -0.030f, tail);
            float bump = rearBlack(m, q, p);
            d += 0.004f * smoothstep(0.004f, -0.006f, bump);
        }
    }
    float r = archR(p);
    return smax(d, -max(r - ARCH_R, 0.50f - p.y), 0.030f);
}

static float3 wheelSpace(float3 p) { return float3(abs(p.x) - AXLE * SX, p.y - 0.765f, p.z - HUB_Z); }

static Res map(thread const Maps &m, float3 q) {
    float3 p = float3(q.x, abs(q.y), q.z), b = float3(q.x / SX, q.y, q.z);
    Res res = { bodyBase(m, float3(b.x, p.y, p.z)), 0 };
    if (res.d < 0.5f) res.d = bodyDetail(m, b, res.d);
    res.d *= SX;

    // roues : pneu lisse et enjoliveur plein
    float3 w = wheelSpace(p);
    float rad = length(w.xz), bound = max(rad - 0.36f, abs(w.y) - 0.12f);
    if (bound < 0.10f) {
        float2 tq = abs(float2(rad - (TYRE_R - 0.060f), w.y)) - float2(0.060f, 0.105f) + 0.042f;
        float tyre = length(max(tq, 0.0f)) + min(max(tq.x, tq.y), 0.0f) - 0.042f;
        if (tyre < res.d) res = { tyre, 1 };
        float dome = 0.088f - 0.55f * rad * rad;                                   // bombe
        dome -= 0.007f * smoothstep(0.012f, 0.004f, abs(rad - 0.085f));              // cercle central
        float rim = smax(rad - 0.222f, abs(w.y) - dome, 0.016f) * 0.85f;
        if (rim < res.d) res = { rim, 2 };
    } else if (bound < res.d) res = { bound, 1 };

    // retroviseurs : un galet
    float3 mp = p - float3(0.885f, 0.965f, 1.215f);
    float mb = length(mp) - 0.24f;
    if (mb < 0.05f) {
        float3 e = mp; e.x += 0.12f * e.y;
        float mir = smax(ellipsoid(e, float3(0.100f, 0.122f, 0.100f)), -(e.x + 0.045f), 0.035f);
        mir = smin(mir, capsule(p, float3(0.905f, 0.80f, 1.135f), float3(0.895f, 0.93f, 1.160f), 0.026f), 0.06f);
        if (mir < res.d) res = { mir, 3 };
    } else if (mb < res.d) res = { mb, 3 };
    return res;
}

// ---------------------------------------------------------------- matieres
struct Mat { float3 base, f0, emit; float rough, coat; int tag; };   // tag 1 = vitre, 2 = optique

static Mat mat(float3 b, float r, float c) { return { b, float3(0.04f), float3(0), r, c, 0 }; }

static Mat material(thread const Maps &m, constant Uniforms &u, float3 q0, float3 n, int part) {
    float3 q = float3(q0.x / SX, q0.y, q0.z), p = float3(q.x, abs(q.y), q.z);
    Mat paint = mat(u.paint.rgb, 0.20f, 1);
    Mat black = mat(float3(0.016f, 0.017f, 0.020f), 0.22f, 1);
    Mat charcoal = mat(float3(0.050f, 0.053f, 0.060f), 0.42f, 1);
    Mat glass = mat(float3(0.010f, 0.016f, 0.026f), 0.03f, 1); glass.f0 = float3(0.055f); glass.tag = 1;
    if (part == 1) return mat(float3(0.020f, 0.021f, 0.024f), 0.60f, 1);
    if (part == 2) { Mat c = mat(float3(0.52f, 0.54f, 0.57f), 0.30f, 1); c.f0 = float3(0.12f); return c; }
    if (part == 3) return black;

    float r = archR(p);
    if (r < ARCH_R + 0.006f && p.y < halfWidth(p, r) - 0.022f && p.y > 0.3f && p.z < 0.78f) return mat(float3(0.008f), 0.9f, 0);
    if (p.z < 0.235f) return mat(float3(0.012f), 0.8f, 0.2f);

    if (p.y > 0.60f && p.x > 0.0f && p.x < 1.30f && doorGlass(p) < 0) return glass;
    if (p.x > 0.15f && p.x < 1.45f && p.z > 1.15f && windshield(p) < 0) return glass;

    if (p.x > 1.35f) {
        float uu = frontU(p), head = faceMap(m, 0, uu, p.z);
        if (head < 0) {
            Mat o = mat(float3(0.010f, 0.011f, 0.014f), 0.06f, 1); o.tag = 2;
            float refl = lampD(head, uu, p.z);
            if (refl < 0) {     // cerclage clair, coeur argente
                bool ring = refl > -0.017f;
                o.base = ring ? float3(0.95f) : mix(float3(0.17f, 0.19f, 0.23f), float3(0.50f, 0.54f, 0.60f), smoothstep(0.76f, 0.94f, p.z));
                o.emit = mix(ring ? float3(0.34f) : float3(0.05f), u.accent.rgb * (ring ? float3(6.5f, 6.8f, 7.2f) : mix(float3(0.42f, 0.50f, 0.66f), float3(0.95f, 1.05f, 1.20f), smoothstep(0.95f, 0.76f, p.z))), u.lightsOn);
            } else if (faceMap(m, 10, uu, p.z) < 0) { o.base = float3(0.95f, 0.34f, 0.03f); o.emit = float3(0.14f, 0.04f, 0.0f); }
            return o;
        }
        if (faceMap(m, 7, q.y, p.z) < 0) { Mat b = mat(float3(0.90f, 0.91f, 0.92f) * mix(float3(1), u.accent.rgb, u.night), 0.35f, 1); b.emit = 0.20f * mix(float3(1), 2.2f * u.accent.rgb, u.night); return b; }
        if (plateBox(p) < 0) return mat(float3(0.80f, 0.81f, 0.82f), 0.30f, 1);
        if (faceMap(m, 8, q.y, p.z) < 0) return black;
        if (faceMap(m, 1, p.y, p.z) < 0) return u.accent.w > 0 && trimLine(p) < 0 ? mat(float3(0.80f, 0.81f, 0.82f), 0.20f, 1) : charcoal;
        if (faceMap(m, 2, p.y, p.z) < 0) return charcoal;
    }
    if (p.x < -1.55f) {
        float ru = rearU(p);
        if (faceMap(m, 3, ru, p.z) < 0) {
            Mat t = mat(float3(0.56f, 0.006f, 0.011f), 0.06f, 1); t.tag = 2;
            t.emit = float3(0.07f, 0.0008f, 0.0014f) * (1 + 21 * u.lightsOn);
            if (faceMap(m, 11, ru, p.z) < 0) { t.base = float3(0.60f, 0.61f, 0.64f); t.emit = float3(0.05f); }
            return t;
        }
        if (faceMap(m, 4, ru, p.z) < 0) return black;
        if (p.x < -1.86f && faceMap(m, 5, q.y, p.z) < 0) return glass;
        float corner = faceMap(m, 9, ru, p.z);
        if (corner < 0 && box3(float3(ru - 0.012f, p.z - 0.705f, 0), float3(0.040f, 0.056f, 1), 0.014f) < 0) {
            Mat t = mat(float3(0.55f, 0.006f, 0.010f), 0.10f, 1); t.tag = 2; t.emit = float3(0.05f, 0, 0) * (1 + 6 * u.lightsOn); return t;
        }
        if (rearBlack(m, q, p) < 0) return charcoal;
    }
    return paint;
}

// ---------------------------------------------------------------- lancer de chemins
static uint pcg(thread uint &s) { s = s * 747796405u + 2891336453u; uint w = ((s >> ((s >> 28u) + 4u)) ^ s) * 277803737u; return (w >> 22u) ^ w; }
static float rnd(thread uint &s) { return float(pcg(s) >> 8) * (1.0f / 16777216.0f); }

static float3x3 basis(float3 n) {
    float s = n.z >= 0 ? 1 : -1, a = -1 / (s + n.z), b = n.x * n.y * a;
    return float3x3(float3(1 + s * n.x * n.x * a, s * b, -s * n.x), float3(b, s + n.y * n.y * a, -n.y), n);
}
static float3 cosDir(float3 n, thread uint &s) { float a = 6.28318f * rnd(s), r2 = rnd(s), r = sqrt(r2); return basis(n) * float3(r * cos(a), r * sin(a), sqrt(1 - r2)); }

static float3 normalAt(thread const Maps &m, float3 p) {
    const float e = 0.0016f; const float2 k = float2(1, -1);
    return normalize(k.xyy * map(m, p + k.xyy * e).d + k.yyx * map(m, p + k.yyx * e).d + k.yxy * map(m, p + k.yxy * e).d + k.xxx * map(m, p + k.xxx * e).d);
}

static bool boxHit(float3 o, float3 d, thread float &t0, thread float &t1) {
    float3 lo = float3(-2.12f, -1.14f, -0.01f), hi = float3(2.28f, 1.14f, 1.90f), inv = 1 / d;
    float3 a = (lo - o) * inv, b = (hi - o) * inv, mn = min(a, b), mx = max(a, b);
    t0 = max(max(mn.x, mn.y), max(mn.z, 0.0f)); t1 = min(mx.x, min(mx.y, mx.z));
    return t1 > t0;
}
static bool march(thread const Maps &m, float3 o, float3 d, thread float &t, thread int &part, int steps) {
    float t0, t1; if (!boxHit(o, d, t0, t1)) return false;
    t = t0;
    for (int i = 0; i < steps && t < t1; i++) {
        Res r = map(m, o + d * t);
        if (r.d < 0.00045f) { part = r.part; return true; }
        t += r.d * (r.part == 2 ? 0.55f : 0.72f);
    }
    return false;
}

// studio : dome doux, grande boite a lumiere zenithale, bandeau lateral
static float3 env(float3 d, constant Uniforms &u) {
    float c = cos(u.envAz), s = sin(u.envAz);
    float3 v = float3(c * d.x + s * d.y, -s * d.x + c * d.y, d.z);   // repere lie a la camera : +x vers la camera, +y a sa droite
    float up = clamp(d.z, 0.0f, 1.0f);
    float3 col = mix(float3(0.13f, 0.155f, 0.20f), float3(0.40f, 0.43f, 0.48f), smoothstep(0.0f, 0.60f, up));
    col *= mix(1.0f, 0.55f, smoothstep(0.20f, 0.0f, up));
    float top = smoothstep(0.62f, 0.76f, v.z) * smoothstep(0.75f, 0.45f, abs(v.y + 0.1f)) * mix(0.10f, 1.0f, smoothstep(-0.50f, -0.02f, v.x - 0.45f * v.y));
    col += float3(1.25f, 1.24f, 1.21f) * top;
    col *= mix(1.0f, 0.62f, smoothstep(-0.1f, 0.8f, v.y) * smoothstep(0.9f, 0.3f, v.z));
    float el = v.z, az = atan2(v.y, v.x);
    float strip = smoothstep(0.16f, 0.24f, el) * smoothstep(0.62f, 0.52f, el) * smoothstep(-1.75f, -1.45f, az) * smoothstep(-0.45f, -0.75f, az);
    col += float3(1.15f, 1.15f, 1.17f) * strip;
    float rim = smoothstep(0.10f, 0.2f, el) * smoothstep(0.60f, 0.5f, el) * smoothstep(1.7f, 2.0f, az) * smoothstep(2.9f, 2.6f, az);
    col *= mix(float3(1), float3(0.26f, 0.32f, 0.46f), u.night);
    col += float3(0.55f, 0.62f, 0.75f) * rim * mix(1.0f, 1.6f, u.night);
    return col;
}

static float ggxG1(float nv, float a) { float a2 = a * a; return 2 * nv / (nv + sqrt(a2 + (1 - a2) * nv * nv)); }

static float3 keyLight(constant Uniforms &u) { return mix(float3(1.10f, 1.065f, 1.00f), float3(0.32f, 0.37f, 0.48f), u.night) * u.pad1; }

static float3 trace(thread const Maps &m, constant Uniforms &u, float3 o, float3 d, int part, float t, thread uint &s, bool startHit) {
    float3 L = 0, T = 1;
    bool hit = startHit;
    for (int b = 0; b < 5; b++) {
        if (b > 0) hit = march(m, o, d, t, part, 110);
        float tg = d.z < -1e-4f ? -o.z / d.z : 1e9f;
        float3 p, n; Mat k;
        if (hit && t < tg) {
            p = o + d * t; n = normalAt(m, p);
            if (dot(n, d) > 0) n = normalize(n - 1.02f * dot(n, d) * d);
            k = material(m, u, p, n, part);
        } else if (tg < 60) {
            p = o + d * tg; n = float3(0, 0, 1); k = mat(u.ground.rgb, 0.8f, 0);
        } else { L += T * env(d, u); break; }
        L += T * k.emit;
        o = p + n * 0.0025f;

        float cosV = max(dot(n, -d), 0.02f);
        float3 F = k.coat > 0 ? k.f0 + (1 - k.f0) * pow(1 - cosV, 5.0f) * (1 - k.rough * 0.7f) : float3(0);
        F *= k.coat;
        float pS = clamp(max(F.x, max(F.y, F.z)), 0.0f, 1.0f);
        if (pS > 0) pS = b == 0 ? clamp(pS, k.base.g > 0.5f ? 0.15f : 0.5f, 0.95f) : clamp(pS, 0.12f, 0.95f);
        if (rnd(s) < pS) {
            float a = max(k.rough * k.rough, 0.0015f);
            float3x3 B = basis(n); float3 v = float3(dot(-d, B[0]), dot(-d, B[1]), dot(-d, B[2]));
            float3 vh = normalize(float3(a * v.x, a * v.y, max(v.z, 0.01f)));       // GGX, normales visibles
            float l2 = vh.x * vh.x + vh.y * vh.y; float3 t1 = l2 > 0 ? float3(-vh.y, vh.x, 0) / sqrt(l2) : float3(1, 0, 0), t2 = cross(vh, t1);
            float rr = sqrt(rnd(s)), ph = 6.28318f * rnd(s), h1 = rr * cos(ph), h2 = rr * sin(ph), q = 0.5f * (1 + vh.z);
            h2 = (1 - q) * sqrt(1 - h1 * h1) + q * h2;
            float3 h = h1 * t1 + h2 * t2 + sqrt(max(0.0f, 1 - h1 * h1 - h2 * h2)) * vh; h = normalize(float3(a * h.x, a * h.y, max(1e-4f, h.z)));
            float3 lv = reflect(-v, h); if (lv.z <= 0) break;
            d = B * lv; T *= F / pS * ggxG1(lv.z, a);
        } else {
            T *= k.base * (1 - F) / (1 - pS);
            // lumiere principale, echantillonnee directement
            float3 kd = normalize(u.keyDir.xyz + u.keyDir.w * (cosDir(u.keyDir.xyz, s) - u.keyDir.xyz * 0.66f));
            float nl = dot(n, kd);
            if (nl > 0) { float ts; int ps; if (!march(m, o, kd, ts, ps, 90)) L += T * keyLight(u) * nl; }
            d = cosDir(n, s);
        }
        float mx = max(T.x, max(T.y, T.z)); if (mx < 0.01f) break;
        if (b > 2) { if (rnd(s) > mx) break; T /= mx; }
    }
    return min(L, 12.0f);
}

kernel void render(texture2d_array<float> side [[texture(0)]], texture2d_array<float> face [[texture(1)]],
                   constant Uniforms &u [[buffer(0)]], device float4 *beauty [[buffer(1)]],
                   device float4 *glass [[buffer(2)]], device float4 *optics [[buffer(3)]], device float4 *ground [[buffer(4)]],
                   uint2 id [[thread_position_in_grid]]) {
    Maps m = { side, face };
    uint i = id.y * u.width + id.x;
    uint s = (i * 9781u + u.frame * 6271u) ^ 0x9e3779b9u; pcg(s); s ^= u.frame * 26699u; pcg(s);
    float4 B = 0, G = 0, O = 0, S = 0;
    for (uint k = 0; k < u.spp; k++) {
        // filtre de reconstruction en tente
        float r1 = 2 * rnd(s), r2 = 2 * rnd(s);
        float2 j = float2(r1 < 1 ? sqrt(r1) - 1 : 1 - sqrt(2 - r1), r2 < 1 ? sqrt(r2) - 1 : 1 - sqrt(2 - r2)) * 0.75f;
        float2 ndc = (float2(id) + 0.5f + j) / float(u.width) * 2 - 1; ndc.y = -ndc.y; ndc -= u.shift;
        float3 d = normalize(u.camFwd.xyz + u.camFwd.w * (ndc.x * u.camRight.xyz + ndc.y * u.camUp.xyz)), o = u.camPos.xyz;
        float t = 0; int part = 0;
        if (march(m, o, d, t, part, 360)) {
            float3 c = trace(m, u, o, d, part, t, s, true);
            float3 p = o + d * t; Mat mm = material(m, u, p, normalAt(m, p), part);
            B += float4(c, 1);
            if (mm.tag == 1) G += float4(c, 1);
            if (mm.tag == 2) O += float4(c, 1);
        } else if (d.z < 0) {
            // recepteur d'ombre : part de lumiere masquee par le vehicule
            float3 p = o + d * (-o.z / d.z); p.z = 0.001f;
            float3 n = float3(0, 0, 1), dd = cosDir(n, s); float ts; int ps;
            float3 e = env(dd, u); float full = dot(e, 0.333f), lit = march(m, p, dd, ts, ps, 90) ? 0 : full;
            float3 kd = normalize(u.keyDir.xyz + u.keyDir.w * (cosDir(u.keyDir.xyz, s) - u.keyDir.xyz * 0.66f));
            float kk = dot(keyLight(u), 0.333f) * max(kd.z, 0.0f);
            full += kk; if (kk > 0 && !march(m, p, kd, ts, ps, 90)) lit += kk;
            S += float4(full, lit, 0, 1);
        }
    }
    beauty[i] += B; glass[i] += G; optics[i] += O; ground[i] += S;
}
