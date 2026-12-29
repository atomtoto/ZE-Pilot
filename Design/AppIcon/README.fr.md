# Icônes ZE-Pilot

[English](README.md)

Kangoo Z.E. fourgon (génération 2, phase 2) modélisé en 3D et décliné en icônes Icon Composer : six angles, en deux couleurs de fond.

Le dessin est volontairement épuré : ne restent que les traits qui signent le modèle, c'est-à-dire les phares à masque noir
et réflecteur en D, le bandeau de calandre, les feux verticaux, les vitres et l'embouti du flanc.

| Fichier | Angle |
| --- | --- |
| `icons/ZEPilotAvant34.icon` | trois quarts avant |
| `icons/ZEPilotFace.icon` | face avant |
| `icons/ZEPilotProfil.icon` | profil |
| `icons/ZEPilotArriere34.icon` | trois quarts arrière |
| `icons/ZEPilotPlongee.icon` | vue plongeante |
| `icons/ZEPilotRegard.icon` | gros plan avant |

Chaque angle existe aussi sur fond jaune, comme les Kangoo postaux, avec le suffixe `Jaune` (`ZEPilotFaceJaune.icon`).
En mode sombre, cette variante passe sur fond graphite avec les phares et l'éclair jaunes.

Les joncs clairs de la calandre n'apparaissent que sur les deux vues proches, face et gros plan (`trim` dans `Views.swift`).

`KangooZE.usdz` est le même modèle en maillage, en mètres. La caisse est raccourcie de 7 % et les roues agrandies de 7 %
par rapport aux cotes réelles, pour une silhouette plus lisible en petit (`SX` et `TYRE_R` dans `kangoo.metal`). Il compte environ 800 000 triangles.
Le choix de l'icône dans l'app iOS en utilise un plus léger, que `build.sh` exporte aussi (`render src --usdz sortie.usdz 20`, pas en millimètres).

## Calques

Du premier plan vers le fond : halo des phares (mode sombre seulement), vitres en Liquid Glass, fourgon, ombre au sol.
Le fourgon et les vitres ont une image de jour et une image de nuit, choisies par `image-name-specializations`.

## Modifier

- `src/Shapes.swift` : contours 2D de la carrosserie et des feux
- `src/kangoo.metal` : volume (champ de distance), vitres avant, matières, lumière
- `src/Views.swift` : angles de vue, cadrage et thèmes de couleur ; ajouter une ligne ici et dans `VIEWS` ou `THEMES`
  de `make_icons.py` crée une icône ou une couleur (la carrosserie reflète le fond, d'où un rendu par couleur)
- `src/make_icons.py` : dégradés de fond et réglages Icon Composer

Puis `./build.sh` (ou `./build.sh 48` pour un essai rapide). Xcode suffit, aucune dépendance. `./build.sh images` refait seulement
les images, dont celles de l'app iOS, à partir des icônes déjà là.

L'écusson de calandre porte un éclair et non le losange de Renault, qui est une marque déposée. L'éclair est dessiné
pour ce projet : Apple n'autorise pas les SF Symbols, ni les dessins trop ressemblants, dans une icône d'app.
