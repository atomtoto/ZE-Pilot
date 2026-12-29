# ZE-Pilot icons

[Français](README.fr.md)

A Kangoo Z.E. van (second generation, phase 2) modelled in 3D and turned into Icon Composer icons: six angles, in two background colours.

The design is deliberately minimal. It keeps only the features that identify the van: the black-masked headlights with their
D-shaped reflector, the grille band, the upright tail lights, the windows and the pressed side panel.

| File | Angle |
| --- | --- |
| `icons/ZEPilotAvant34.icon` | front three-quarter |
| `icons/ZEPilotFace.icon` | front |
| `icons/ZEPilotProfil.icon` | side |
| `icons/ZEPilotArriere34.icon` | rear three-quarter |
| `icons/ZEPilotPlongee.icon` | from above |
| `icons/ZEPilotRegard.icon` | front close-up |

Each angle also comes on a yellow background, like the postal Kangoos, with the `Jaune` suffix (`ZEPilotFaceJaune.icon`).
In dark mode that variant has a graphite background, with yellow headlights and bolt.

The light grille trim only appears on the two close views, front and front close-up (`trim` in `Views.swift`).

`KangooZE.usdz` is the same model as a mesh, in metres. The body is 7% shorter and the wheels 7% larger than the real
dimensions, so the shape reads better at small sizes (`SX` and `TYRE_R` in `kangoo.metal`). It has about 800,000 triangles.
The icon picker of the iOS app uses a lighter one, which `build.sh` exports too (`render src --usdz output.usdz 20`, step in millimetres).

## Layers

Front to back: headlight glow (dark mode only), Liquid Glass windows, van, ground shadow.
The van and the windows each have a day and a night image, selected by `image-name-specializations`.

## Editing

- `src/Shapes.swift`: 2D outlines of the body and lights
- `src/kangoo.metal`: volume (distance field), front windows, materials, lighting
- `src/Views.swift`: angles, framing and colour themes; adding a line here and in `VIEWS` or `THEMES`
  in `make_icons.py` creates an icon or a colour (the body reflects the background, hence one render per colour)
- `src/make_icons.py`: background gradients and Icon Composer settings

Then run `./build.sh` (or `./build.sh 48` for a quick try). It only needs Xcode. `./build.sh images` only exports the pictures again,
including those of the iOS app, from the icons that are there.

The grille badge is a lightning bolt, not Renault's diamond, which is a trademark. The bolt is drawn for this project:
Apple does not allow SF Symbols, or confusingly similar glyphs, in app icons.
