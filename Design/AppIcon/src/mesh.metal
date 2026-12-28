// Suite de kangoo.metal : evaluation du champ et des matieres pour l'export maille.
struct GridInfo { float4 origin; uint4 dim; };   // origin.w = pas

kernel void sampleGrid(texture2d_array<float> side [[texture(0)]], texture2d_array<float> face [[texture(1)]],
                       constant GridInfo &g [[buffer(0)]], device float *out [[buffer(1)]], uint3 id [[thread_position_in_grid]]) {
    Maps m = { side, face };
    out[(id.z * g.dim.y + id.y) * g.dim.x + id.x] = map(m, g.origin.xyz + g.origin.w * float3(id)).d;
}

static int matClass(thread const Maps &m, constant Uniforms &u, float3 p, float3 n) {
    Mat k = material(m, u, p, n, map(m, p).part);
    if (k.tag == 1) return 1;                                               // vitre
    if (k.tag == 2) {
        if (k.base.r > 0.5f && k.base.g < 0.05f) return 5;                  // rouge
        if (k.base.r > 0.8f && k.base.b < 0.1f) return 6;                   // ambre
        return k.base.r > 0.12f ? 7 : 3;                                    // optique claire ou masque noir
    }
    if (k.f0.r > 0.10f) return 8;                                           // enjoliveur
    if (all(k.base == u.paint.rgb)) return 0;                               // peinture
    if (k.base.r > 0.7f) return 9;                                          // eclair
    return k.rough < 0.3f ? 3 : k.rough < 0.5f ? 2 : 4;                     // noir laque, noir grain, caoutchouc
}

// projette chaque point sur la surface, renvoie position + matiere et normale
kernel void projectPoints(texture2d_array<float> side [[texture(0)]], texture2d_array<float> face [[texture(1)]],
                          constant Uniforms &u [[buffer(0)]], device float4 *pos [[buffer(1)]], device float4 *nrm [[buffer(2)]],
                          uint id [[thread_position_in_grid]]) {
    Maps m = { side, face };
    float3 p = pos[id].xyz, n = normalAt(m, p);
    for (int i = 0; i < 4; i++) { p -= n * clamp(map(m, p).d, -0.004f, 0.004f) * 0.9f; n = normalAt(m, p); }
    pos[id] = float4(p, float(matClass(m, u, p, n))); nrm[id] = float4(n, 0);
}

// pour chaque arete a cheval sur deux matieres : point de passage par dichotomie
kernel void crossEdges(texture2d_array<float> side [[texture(0)]], texture2d_array<float> face [[texture(1)]],
                       constant Uniforms &u [[buffer(0)]], device float4 *a [[buffer(1)]], device const float4 *b [[buffer(2)]],
                       uint id [[thread_position_in_grid]]) {
    Maps m = { side, face };
    float3 p0 = a[id].xyz, p1 = b[id].xyz; int ca = int(a[id].w + 0.5f); float lo = 0, hi = 1;
    for (int i = 0; i < 8; i++) { float t = 0.5f * (lo + hi); float3 p = mix(p0, p1, t); if (matClass(m, u, p, normalAt(m, p)) == ca) lo = t; else hi = t; }
    a[id] = float4(mix(p0, p1, 0.5f * (lo + hi)), 0.5f * (lo + hi));
}
