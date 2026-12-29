# General
Ask clarifying questions whenever my requests are ambiguous.
Prefer committing and pushing directly to `main`.
Avoid creating unnecessary long docs/README.

# ZE-Pilot

iOS and Android apps, and the protocol, to talk to a Renault Kangoo Z.E. over CAN through an OBD2 adapter.

- **Status.** Both apps are complete and tested on simulators only: nothing has been tried on a real adapter or van yet.
- **Layout.** `Protocol` holds what both apps know about the van and the adapters, and the test vectors both must pass. `iOS/ZEPilotCore` and `Android/core` are the engines (adapter dialogue, decoding, demo van), without UI. Change the data in `Protocol`, never in code.
- **Vehicle safety.** This talks to a real car. Stay read-only: do not send anything that writes to an ECU, clears fault codes or actuates something unless the owner explicitly asks for it. The owner allowed one exception in the apps: clearing the fault codes of one computer, after a confirmation and only when the van is stationary. Never clear codes on the real van as part of a test.
- **No invented data.** Every CAN ID, PID, request, scaling factor and unit needs a source: a capture from the car or a cited reference. Mark what has not been verified on the car, and ask the owner about anything unknown.
- **iOS and Android parity.** Every feature, screen, setting and command must exist in both apps, each built the native way for its platform. One that exists on a single platform is a gap to close, not a platform limitation. If a platform genuinely cannot do it, say so explicitly and ask the owner before leaving it out. One exception, decided by the owner: the 3D app icon picker is only on iOS. Android keeps a list, with the same icons and the same blue or yellow color for the app.
- **Trademark.** Do not use Renault's diamond logo. The icon's grille badge is a lightning bolt instead.

# Build and test

- iOS engine: `swift test --package-path iOS/ZEPilotCore`
- iOS app, from `iOS`: `xcodebuild -project ZEPilot.xcodeproj -scheme ZEPilot -destination 'id=<UDID>' test`
- Android, from `Android`: `./gradlew :core:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`, then `./gradlew --stop`. `JAVA_HOME` can be the `Contents/jbr/Contents/Home` of Android Studio.
- Debug builds of the iOS app open on a given screen with the launch arguments `demo=driving tab=battery van=ze22 accent=yellow`.

# Icons

`Design/AppIcon` holds the Icon Composer icons and the 3D model they come from (see its `README.md`). `icons/`, `previews/` and `KangooZE.usdz` are generated: do not edit them by hand. Change `src/`, then run `Design/AppIcon/build.sh` (`build.sh 48` for a quick try). It only needs Xcode. It also exports what the icon picker shows: `iOS/ZEPilot/Van/KangooZE.usdz`, the light model that turns, and the `IconPictures` of the asset catalog, the real icons at rest.

# Android

The SwiftUI and iOS simulator rules below are for the iOS app. The Android app is native-first the Android way: never recreate the iOS look there.

Android emulators are shared between agents too. Run `adb devices` first: an emulator you did not boot in this session is someone else's, so do not install on it, drive it or shut it down. Run no more than one emulator on this Mac, and shut down the one you booted.

<!-- BEGIN SHARED -->
<!-- Managed by Agent-Guidelines. Edit project rules outside this block. -->

## README language

Every README must have an English version. Additional translations are welcome.

# Simulators
Several agents may work on this Mac at the same time. Share the simulators carefully:
- Before using a simulator, run `xcrun simctl list devices booted`. A booted simulator you did not boot in this session belongs to another agent: don't install, launch, erase, shut down or drive anything on it.
- Pick another simulator instead (an available one that is shut down, or `xcrun simctl clone` if none fits), and target it by UDID in every command (`-destination 'id=<UDID>'`, `simctl … <UDID>`), never `booted`.
- Keep the Mac responsive: no more than two simulators booted at once, and one `xcodebuild` build/test at a time. If that limit is reached, wait for the other agent to finish instead of booting more.
- Shut down the simulators you booted (and delete the ones you cloned) when you are done.

# SwiftUI Native-First Design

When building or modifying the UI of this app, follow a **native-first SwiftUI approach**.

The goal is for the app to feel like a first-party Apple app: simple, system-consistent, adaptive, accessible, and based as much as possible on standard SwiftUI components and behaviors.

## Core rule

**Always prefer an existing native SwiftUI component or system behavior over a custom implementation.**

Before creating a custom UI component, modifier, interaction, animation, navigation system, control, or visual effect, first check whether SwiftUI already provides an appropriate native solution.

## Prefer native APIs

Prefer components and APIs such as:

- `NavigationStack`
- `NavigationSplitView`
- `List`
- `Form`
- `Section`
- `ScrollView`
- `Button`
- `Toggle`
- `Picker`
- `Menu`
- `ControlGroup`
- `TextField`
- `SecureField`
- `Slider`
- `ProgressView`
- `Label`
- `ContentUnavailableView`
- `DisclosureGroup`
- `TabView`
- `.toolbar`
- `.searchable`
- `.sheet`
- `.popover`
- `.alert`
- `.confirmationDialog`
- `.contextMenu`
- `.swipeActions`
- `.refreshable`
- `.navigationTitle`
- `.navigationDestination`

Use native presentation, navigation, gestures, scrolling behavior, transitions, keyboard handling, selection behavior, and accessibility whenever possible.

## Visual design

Prefer system-provided styling:

- semantic colors such as `.primary`, `.secondary`, `.tertiary`, etc.
- system backgrounds and materials
- native button styles
- native list and form appearances
- SF Symbols
- system typography and Dynamic Type
- standard spacing and platform conventions
- native Liquid Glass / material APIs when available

Avoid manually recreating Apple UI with rectangles, gradients, overlays, blur layers, custom shadows, or hard-coded dimensions when the system already provides the intended appearance.

**Do not interpret “Apple-like” as “recreate Apple’s visual appearance manually.”**

## Avoid unnecessary custom UI

Do **not** create custom versions of:

- navigation bars
- tab bars
- toolbars
- sheets
- alerts
- menus
- context menus
- segmented controls
- switches
- search bars
- list rows
- disclosure indicators
- swipe actions
- standard buttons

**unless the native SwiftUI implementation genuinely cannot satisfy the required behavior.**

Do not build a custom component merely to obtain a slightly different visual appearance.

## Custom components

Custom views are still appropriate for **app-specific content** and reusable composition.

However, custom controls or system-like UI should only be introduced when:

1. no suitable native SwiftUI API exists,
2. the product requirement cannot reasonably be achieved by composing native APIs,
3. or there is a clear functional reason for deviating from platform conventions.

When introducing such a component, keep the custom implementation as small as possible and continue using native SwiftUI primitives internally.

## UIKit / AppKit

Do not use UIKit/AppKit bridges (`UIViewRepresentable`, `UIViewControllerRepresentable`, etc.) unless SwiftUI lacks the necessary capability.

Prefer modern SwiftUI APIs even if an older UIKit solution is more familiar.

## Adaptivity

Avoid hard-coded layouts designed for one specific iPhone.

Prefer:

- intrinsic sizing
- adaptive layouts
- safe areas
- Dynamic Type
- semantic alignment
- environment values
- size classes only when genuinely necessary

The UI should naturally adapt across supported Apple devices and accessibility settings.

## Decision rule

When several implementations are possible, choose them in this order:

**Native SwiftUI API → composition of native SwiftUI components → small custom SwiftUI component → UIKit/AppKit bridge → fully custom control**

The desired result is not merely an interface that visually resembles iOS. It should **behave like iOS because it is built from the same system primitives Apple expects apps to use.**

For this project, follow this hierarchy by default: **native SwiftUI → native composition → custom only when necessary.** You can ask the user when you think custom components would be better.

# Visuals Use SF Pro

In **every** visual made for this app (App Store header and search results images, captioned screenshots, social previews, promotional images, website or README graphics), set all text in **SF Pro** or one of its variants: SF Pro Display, Text or Rounded, SF Compact, SF Mono.

Never use another typeface, not even for a headline, a formula or a label. Real screenshots are the only exception: keep the text exactly as the app renders it.

<!-- END SHARED -->
