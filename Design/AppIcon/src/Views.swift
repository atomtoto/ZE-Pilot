import simd

/// Une prise de vue. azimut 0 = face avant, 90 = flanc gauche, 180 = arriere.
struct View {
    var name: String
    var azimuth: Float, elevation: Float
    var fov: Float = 20            // degres ; plus petit = perspective plus ecrasee
    var span: Float = 4.9          // largeur visible au niveau de la cible, en metres
    var target = SIMD3<Float>(0, 0, 0.85)
    var shift = SIMD2<Float>(0, 0)
    var roll: Float = 0
    var keyOffset: Float = 45      // lumiere principale, en degres a gauche de la camera
    var key: Float = 1             // intensite de la lumiere principale
    /// Cadrage automatique : largeur (ou hauteur) occupee par le vehicule et centre de son cadre, en fraction de l'icone.
    var fill: Float? = 0.86
    var center = SIMD2<Float>(0.5, 0.5)
    var glow: Float = 1            // force du halo des feux, la nuit
    var trim = false               // joncs de calandre : seulement sur les vues proches

    static let all: [View] = [
        View(name: "avant34", azimuth: 38, elevation: 14, fov: 26, span: 4.7, fill: 0.85, center: [0.5, 0.51]),
        View(name: "face", azimuth: 0, elevation: 7, fov: 22, span: 2.9, fill: 0.80, center: [0.5, 0.51], trim: true),
        View(name: "profil", azimuth: 90, elevation: 4, fov: 14, span: 5.0, keyOffset: 62, key: 0.9, fill: 0.89, center: [0.5, 0.52]),
        View(name: "arriere34", azimuth: 142, elevation: 14, fov: 26, span: 4.7, keyOffset: -48, fill: 0.85, center: [0.5, 0.51], glow: 0.2),
        View(name: "plongee", azimuth: 40, elevation: 42, fov: 22, span: 5.0, key: 0.9, fill: 0.80, center: [0.5, 0.51]),
        View(name: "regard", azimuth: 32, elevation: 9, fov: 28, span: 2.35, target: SIMD3(1.75, 0.35, 0.86), fill: nil, trim: true),
    ]
}

/// Une couleur de fond. Le sol renvoie sa teinte sur la carrosserie, d'ou un rendu par theme.
struct Theme {
    var name: String
    var day: SIMD3<Float>, night: SIMD3<Float>
    var accent = SIMD3<Float>(1, 1, 1)      // phares et eclair, la nuit

    static let all: [Theme] = [
        Theme(name: "bleu", day: [0.20, 0.38, 0.62], night: [0.03, 0.06, 0.14]),
        Theme(name: "jaune", day: [0.80, 0.50, 0.07], night: [0.09, 0.08, 0.06], accent: [1.0, 0.63, 0.12]),
    ]
}
