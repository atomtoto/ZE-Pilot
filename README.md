# ZE Pilot

[Français](README.fr.md)

ZE Pilot is an iOS and Android app that reads a Renault Kangoo Z.E. (22 and 33) through an OBD-II adapter.
It asks the van's own computers, not only the generic OBD-II ones.

> The apps have not been tried on a real van yet. Each value says how well it is known: checked on a van, seen on a van, or only published.

## What it does

- **Overview:** charge, range, power used or recovered, speed, charging in progress
- **Battery:** health, temperatures, power limits, and the voltage of each of the 96 cells
- **Values:** 175 values from 15 computers, with their history and their source
- **Diagnostics:** fault codes of every computer, and a console that only accepts read requests
- **Recordings:** trips and charges, with charts and CSV export
- **Demo:** a simulated van, to try everything without an adapter

ZE Pilot only reads. The one exception is clearing fault codes: you ask for it, one computer at a time, and the van must be parked.

## Adapters

Bluetooth LE: Vgate iCar Pro and vLinker, OBDLink CX, Veepeak, Viecar, Konnwei, UniCarScan, Carista EVO, WiCAN, LELink, and most ELM327-compatible ones.
Wi-Fi: OBDLink, WiCAN, and any ELM327-compatible adapter whose address you know.

Bluetooth Classic adapters are not supported: iOS does not let apps use them.

## Build

- **iOS 26 or later:** open `iOS/ZEPilot.xcodeproj` in Xcode and run.
- **Android 9 or later:** open `Android` in Android Studio and run.

Both apps read the same description of the van and pass the same test vectors: see [`Protocol`](Protocol/README.md).

ZE Pilot is not affiliated with Renault.
