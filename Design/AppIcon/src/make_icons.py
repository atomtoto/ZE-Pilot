#!/usr/bin/env python3
"""Assemble les documents Icon Composer (.icon) a partir des calques rendus.

usage : make_icons.py <calques> <dossier de sortie>
"""
import json, shutil, sys
from pathlib import Path

VIEWS = {
    "avant34": "ZEPilotAvant34",
    "face": "ZEPilotFace",
    "profil": "ZEPilotProfil",
    "arriere34": "ZEPilotArriere34",
    "plongee": "ZEPilotPlongee",
    "regard": "ZEPilotRegard",
}

# Degrades de fond (haut, bas), en clair puis en sombre. Le suffixe complete le nom du fichier.
THEMES = {
    "bleu": {
        "suffix": "",
        "day": ["display-p3:0.36000,0.66000,0.93000,1.00000", "display-p3:0.10000,0.38000,0.76000,1.00000"],
        "night": ["display-p3:0.08500,0.16000,0.31000,1.00000", "display-p3:0.01800,0.04200,0.10500,1.00000"],
    },
    "jaune": {   # jaune des Kangoo postaux
        "suffix": "Jaune",
        "day": ["display-p3:1.00000,0.86000,0.32000,1.00000", "display-p3:0.98000,0.74000,0.10000,1.00000"],
        "night": ["display-p3:0.21000,0.20500,0.19500,1.00000", "display-p3:0.05000,0.04900,0.04600,1.00000"],
    },
}


def gradient(stops):
    return {"linear-gradient": stops, "orientation": {"start": {"x": 0.5, "y": 0}, "stop": {"x": 0.5, "y": 1}}}


def specialized(day, dark):
    return [{"value": day}, {"appearance": "dark", "value": dark}]


def layer(name, image=None, dark=None, glass=False, **extra):
    d = {"name": name, "glass": glass, "position": {"scale": 1, "translation-in-points": [0, 0]}, **extra}
    if dark:
        d["image-name-specializations"] = specialized(image, dark)
    else:
        d["image-name"] = image
    return d


def group(name, layers, shadow=0.0, kind="neutral", translucency=None, specular=False, **extra):
    return {
        "name": name, "layers": layers, "lighting": "individual", "specular": specular, "blur-material": None,
        "shadow": {"kind": kind, "opacity": shadow},
        "translucency": {"enabled": translucency is not None, "value": translucency or 0.5},
        **extra,
    }


def document(theme):
    return {
        "fill-specializations": specialized(gradient(theme["day"]), gradient(theme["night"])),
        "groups": [   # du premier plan vers l'arriere-plan
            group("Phares", [layer("Halo", "halo.png", **{"blend-mode": "plus-lighter", "opacity-specializations": specialized(0, 1)})]),
            group("Vitres", [layer("Vitres", "vitres-jour.png", "vitres-nuit.png", glass=True)], translucency=0.25, specular=True),
            group("Fourgon", [layer("Fourgon", "fourgon-jour.png", "fourgon-nuit.png", glass=True)], specular=True),
            group("Sol", [layer("Ombre", "ombre.png")]),
        ],
        "supported-platforms": {"circles": ["watchOS"], "squares": "shared"},
    }


def main():
    root, out = Path(sys.argv[1]), Path(sys.argv[2])
    for key, theme in THEMES.items():
        for view, name in VIEWS.items():
            src = root / key
            if not (src / f"{view}-halo.png").exists():
                continue
            icon = out / f"{name}{theme['suffix']}.icon"
            assets = icon / "Assets"
            assets.mkdir(parents=True, exist_ok=True)
            for a, b in {
                f"{view}-jour-fourgon.png": "fourgon-jour.png", f"{view}-nuit-fourgon.png": "fourgon-nuit.png",
                f"{view}-jour-vitres.png": "vitres-jour.png", f"{view}-nuit-vitres.png": "vitres-nuit.png",
                f"{view}-ombre.png": "ombre.png", f"{view}-halo.png": "halo.png",
            }.items():
                shutil.copyfile(src / a, assets / b)
            (icon / "icon.json").write_text(json.dumps(document(theme), indent=2) + "\n")
            print(icon)


if __name__ == "__main__":
    main()
