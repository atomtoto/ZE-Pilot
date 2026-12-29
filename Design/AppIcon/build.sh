#!/bin/bash
# Reconstruit le modele USDZ, les icones .icon (six angles, deux couleurs) et leurs apercus.
#   ./build.sh          qualite finale (environ 4 min)
#   ./build.sh 48       essai rapide (nombre d'echantillons par pixel)
#   ./build.sh images   seulement les images, a partir des icones existantes
set -euo pipefail
cd "$(dirname "$0")"
SPP="${1:-160}"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT
ICTOOL="$(xcode-select -p)/../Applications/Icon Composer.app/Contents/Executables/ictool"

if [ "$SPP" != images ]; then
swiftc -O src/main.swift src/Shapes.swift src/Views.swift src/MeshExport.swift -o "$TMP/render"
"$TMP/render" src --usdz "$PWD/KangooZE.usdz"
"$TMP/render" src --usdz "$PWD/../../iOS/ZEPilot/Van/KangooZE.usdz" 20   # version legere, pour le choix de l'icone dans l'app
"$TMP/render" src "$TMP/layers" 1024 "$SPP" all
python3 src/make_icons.py "$TMP/layers" icons
fi

mkdir -p previews
for icon in icons/*.icon; do
  for mode in Default Dark; do
    "$ICTOOL" "$icon" --export-image --output-file "$PWD/previews/$(basename "$icon" .icon)-$mode.png" \
      --platform iOS --rendition "$mode" --width 512 --height 512 --scale 1 > /dev/null
  done
done

# Les memes, a la taille du choix de l'icone dans l'app iOS (280 points, en 3x).
CATALOG=../../iOS/ZEPilot/Assets.xcassets/IconPictures
mkdir -p "$CATALOG"
cp ../../iOS/ZEPilot/Assets.xcassets/Contents.json "$CATALOG/Contents.json"
for icon in icons/*.icon; do
  name="$(basename "$icon" .icon)"
  set="$CATALOG/${name}Picture.imageset"
  mkdir -p "$set"
  for mode in Default Dark; do
    "$ICTOOL" "$icon" --export-image --output-file "$TMP/$name-$mode.png" \
      --platform iOS --rendition "$mode" --width 280 --height 280 --scale 3 > /dev/null
    sips -s format heic -s formatOptions 85 "$TMP/$name-$mode.png" --out "$set/$mode.heic" > /dev/null
  done
  cp src/picture.json "$set/Contents.json"
done
