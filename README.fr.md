# ZE Pilot

[English](README.md)

ZE Pilot est une app iOS et Android qui lit un Renault Kangoo Z.E. (22 et 33) avec un adaptateur OBD-II.
Elle interroge les calculateurs du van, et pas seulement l'OBD-II générique.

> Les apps n'ont pas encore été essayées sur un vrai van. Chaque valeur indique sa fiabilité : vérifiée sur un van, vue sur un van, ou seulement publiée.

## Ce qu'elle fait

- **Aperçu :** charge, autonomie, puissance consommée ou récupérée, vitesse, recharge en cours
- **Batterie :** santé, températures, limites de puissance, et tension de chacune des 96 cellules
- **Valeurs :** 125 valeurs de 7 calculateurs, avec leur historique et leur source
- **Diagnostic :** codes défaut de tous les calculateurs, et une console qui n'accepte que des lectures
- **Logs :** trajets et recharges, avec graphiques et export CSV
- **Démo :** un van simulé, pour tout essayer sans adaptateur

ZE Pilot ne fait que lire. Seule exception, l'effacement des codes défaut : à votre demande, un calculateur à la fois, van à l'arrêt.

## Adaptateurs

Bluetooth LE : Vgate iCar Pro et vLinker, OBDLink CX, Veepeak, Viecar, Konnwei, UniCarScan, Carista EVO, WiCAN, LELink, et la plupart des adaptateurs compatibles ELM327.
Wi-Fi : OBDLink, WiCAN, et tout adaptateur compatible ELM327 dont vous connaissez l'adresse.

Les adaptateurs Bluetooth Classic ne sont pas pris en charge : iOS ne permet pas aux apps de les utiliser.

## Compiler

- **iOS 26 ou plus récent :** ouvrez `iOS/ZEPilot.xcodeproj` dans Xcode et lancez l'app.
- **Android 9 ou plus récent :** ouvrez `Android` dans Android Studio et lancez l'app.

Les deux apps lisent la même description du van et passent les mêmes vecteurs de test : voir [`Protocol`](Protocol/README.md).

## En commun avec les autres apps d'Atom

À propos de moi, les commentaires, le soutien et l'aperçu des icônes viennent d'[Atom-Shared](https://github.com/atomtoto/Atom-Shared). Après une mise à jour du paquet dans Xcode, lancez `python3 scripts/sync-atom-shared.py` pour mettre l'app Android à jour, puis committez le résultat.

## Publier

Lancez **TestFlight** ou **Release** dans GitHub Actions. Xcode Cloud compile l'app iPhone ; une release publie aussi l'app Android signée sur GitHub. La mise en place suit [Atom-Shared](https://github.com/atomtoto/Atom-Shared#releases) : les secrets `ASC_KEY_ID`, `ASC_ISSUER_ID` et `ASC_PRIVATE_KEY`, et un workflow Xcode Cloud démarré par les tags `ci/`. Pour Android, ajoutez `ANDROID_KEYSTORE_B64` (le keystore en Base64), `ANDROID_STORE_PASSWORD`, `ANDROID_KEY_ALIAS` et `ANDROID_KEY_PASSWORD`.

ZE Pilot n'est pas affilié à Renault.
