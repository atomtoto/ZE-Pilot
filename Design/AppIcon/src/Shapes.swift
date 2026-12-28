import simd

// Contours 2D du Kangoo II phase 2 (X61), en metres.
// Repere vehicule : x vers l'avant, y vers la gauche, z vers le haut, origine au sol a mi-empattement.
// Cotes : longueur 4,282 - largeur 1,829 - hauteur 1,844 - empattement 2,697.

typealias P = SIMD2<Float>

/// B-spline cubique uniforme fermee. Un point double resserre l'angle, un point triple le rend vif.
func bspline(_ c: [P], steps: Int = 14) -> [P] {
    var out: [P] = []
    let n = c.count
    for i in 0..<n {
        let a = c[(i + n - 1) % n], b = c[i], d = c[(i + 1) % n], e = c[(i + 2) % n]
        for s in 0..<steps {
            let t = Float(s) / Float(steps), t2 = t * t, t3 = t2 * t
            let w0 = (1 - 3 * t + 3 * t2 - t3) / 6
            let w1 = (4 - 6 * t2 + 3 * t3) / 6
            let w2 = (1 + 3 * t + 3 * t2 - 3 * t3) / 6
            let w3 = t3 / 6
            out.append(a * w0 + b * w1 + d * w2 + e * w3)
        }
    }
    return dedupe(out)
}

/// Polygone a sommets arrondis : (x, y, rayon).
func rounded(_ v: [(Float, Float, Float)], steps: Int = 12) -> [P] {
    var out: [P] = []
    let n = v.count
    for i in 0..<n {
        let p = P(v[i].0, v[i].1)
        let a = P(v[(i + n - 1) % n].0, v[(i + n - 1) % n].1), b = P(v[(i + 1) % n].0, v[(i + 1) % n].1)
        let la = simd_length(a - p), lb = simd_length(b - p)
        let r = min(v[i].2, min(la, lb) * 0.499)
        if r < 1e-4 { out.append(p); continue }
        let s = p + (a - p) / la * r, e = p + (b - p) / lb * r
        for k in 0...steps {
            let t = Float(k) / Float(steps), u = 1 - t
            out.append(s * (u * u) + p * (2 * u * t) + e * (t * t))
        }
    }
    return dedupe(out)
}

/// Symetrise une demi-forme (y >= 0, donnee du bas vers le haut).
func mirrored(_ half: [(Float, Float, Float)]) -> [P] {
    rounded(half + half.reversed().map { (-$0.0, $0.1, $0.2) })
}

func dedupe(_ p: [P]) -> [P] {
    var out: [P] = []
    for q in p where out.isEmpty || simd_length(q - out.last!) > 1e-5 { out.append(q) }
    if out.count > 1, simd_length(out[0] - out.last!) < 1e-5 { out.removeLast() }
    return out
}

enum Shapes {
    // MARK: vue de profil (x, z)
    static let side: [[[P]]] = [
        // 0 silhouette
        [bspline([
            P(1.90, 0.215), P(2.08, 0.215), P(2.205, 0.27), P(2.245, 0.42), P(2.243, 0.60), P(2.205, 0.77),
            P(2.135, 0.895), P(2.00, 0.985), P(1.80, 1.065), P(1.58, 1.130), P(1.36, 1.185),
            P(1.235, 1.215), P(1.150, 1.275), P(0.95, 1.425), P(0.74, 1.575), P(0.50, 1.715), P(0.18, 1.800),
            P(-0.25, 1.842), P(-0.75, 1.850), P(-1.25, 1.838), P(-1.62, 1.818), P(-1.86, 1.795), P(-1.945, 1.755),
            P(-1.965, 1.62), P(-1.995, 1.35), P(-2.025, 1.05), P(-2.045, 0.80), P(-2.068, 0.62), P(-2.070, 0.42),
            P(-2.045, 0.28), P(-1.95, 0.225), P(-1.6, 0.215), P(-0.8, 0.215), P(0, 0.215), P(0.8, 0.215), P(1.5, 0.215),
        ])],
        // 1 flanc embouti
        [rounded([(-0.115, 1.000, 0.12), (-0.085, 1.300, 0.3), (-0.050, 1.640, 0.14), (-0.85, 1.665, 0.5), (-1.53, 1.640, 0.26),
                  (-1.725, 1.30, 0.35), (-1.770, 1.010, 0.12), (-0.9, 0.992, 0.4)])],
    ]

    // MARK: vues de face (y, z) et projections obliques des feux (u, z)
    static let face: [[[P]]] = [
        // 0 phare : contour (u croit vers l'exterieur)
        [rounded([(-0.300, 0.732, 0.038), (-0.284, 0.872, 0.075), (-0.130, 0.966, 0.12), (0.04, 1.008, 0.12), (0.200, 1.010, 0.06), (0.262, 0.972, 0.05),
                  (0.250, 0.885, 0.07), (0.165, 0.800, 0.10), (0.0, 0.742, 0.15), (-0.15, 0.722, 0.08)])],
        // 1 bandeau de calandre
        [mirrored([(0.0, 0.655, 0), (0.110, 0.668, 0.06), (0.255, 0.755, 0.10), (0.62, 0.772, 0.03), (0.62, 0.878, 0.03), (0.25, 0.892, 0.1), (0.0, 0.898, 0)])],
        // 2 prise d'air
        [mirrored([(0.0, 0.306, 0), (0.375, 0.312, 0.13), (0.498, 0.440, 0.12), (0.535, 0.618, 0.05), (0.25, 0.632, 0.1), (0.0, 0.636, 0)])],
        // 3 feu arriere : contour, etroit et haut, pointe en bas cote porte
        [rounded([(-0.082, 0.978, 0.014), (-0.090, 1.22, 0.2), (-0.090, 1.448, 0.010), (0.036, 1.448, 0.022), (0.054, 1.30, 0.15), (0.078, 1.150, 0.06), (0.062, 1.085, 0.05), (-0.052, 0.970, 0.025)])],
        // 4 montant noir au-dessus du feu
        [rounded([(-0.090, 1.440, 0.0), (-0.086, 1.64, 0.2), (-0.068, 1.758, 0.022), (-0.024, 1.752, 0.040), (0.022, 1.64, 0.12), (0.036, 1.440, 0.0)])],
        // 5 vitres arriere
        [rounded([(0.022, 1.105, 0.05), (0.640, 1.105, 0.09), (0.622, 1.42, 0.2), (0.552, 1.665, 0.10), (0.2, 1.680, 0.2), (0.022, 1.684, 0.05)]),
         rounded([(-0.022, 1.105, 0.05), (-0.022, 1.684, 0.05), (-0.2, 1.680, 0.2), (-0.552, 1.665, 0.10), (-0.622, 1.42, 0.2), (-0.640, 1.105, 0.09)])],
        // 6 bandeau noir du pare-chocs arriere
        [mirrored([(0.0, 0.500, 0), (0.78, 0.500, 0.0), (0.78, 0.605, 0.0), (0.0, 0.605, 0)])],
        // 7 eclair : trace original, symetrie centrale et angles adoucis dans l'esprit des pictogrammes systeme
        [rounded([(0.024, 0.923, 0.030), (-0.081, 0.780, 0.027), (-0.009, 0.780, 0.004), (-0.024, 0.671, 0.030), (0.081, 0.814, 0.027), (0.009, 0.814, 0.004)])],
        // 8 ecusson
        [bspline([P(0.0, 0.647), P(0.062, 0.647), P(0.116, 0.715), P(0.142, 0.797), P(0.116, 0.879), P(0.062, 0.947), P(0.0, 0.947),
                  P(-0.062, 0.947), P(-0.116, 0.879), P(-0.142, 0.797), P(-0.116, 0.715), P(-0.062, 0.647)])],
        // 9 angle noir du pare-chocs arriere (projection oblique)
        [rounded([(-0.085, 0.50, 0.0), (-0.085, 0.800, 0.035), (0.108, 0.800, 0.045), (0.108, 0.50, 0.06)])],
        // 10 clignotant, angle haut exterieur
        [rounded([(0.118, 0.982, 0.022), (0.198, 0.984, 0.035), (0.226, 0.948, 0.030), (0.212, 0.896, 0.026), (0.140, 0.900, 0.030)])],
        // 11 fenetres claires du feu arriere, ouvertes cote porte
        [rounded([(-0.13, 1.434, 0), (-0.13, 1.240, 0), (-0.052, 1.236, 0.02), (-0.014, 1.300, 0.05), (-0.014, 1.434, 0.014)]),
         rounded([(-0.13, 1.128, 0), (-0.010, 1.134, 0.022), (-0.004, 1.085, 0.03), (-0.062, 1.012, 0.022), (-0.13, 1.012, 0)])],
        // 12 jonc de calandre (cote y > 0) : lame fine au phare, plus large au coude, qui plonge en pointe le long de l'ecusson
        [rounded([(0.56, 0.836, 0), (0.225, 0.848, 0.085), (0.088, 0.704, 0.012), (0.140, 0.717, 0.050), (0.252, 0.801, 0.085), (0.56, 0.809, 0)])],
    ]
}
