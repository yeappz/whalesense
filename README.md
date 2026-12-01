# WhaleSense

Offline acoustic ranging and room mapping for Android and iOS. The map displays measured ranges and walking estimates. Start and Stop control the microphone and sonar.

The dashed line and open ring predict the next return from a mapped wall. A filled marker shows a recent matching echo. Each accepted return adjusts the wall a fraction of the measured difference. Echoes with uncertain direction stay unplaced.

Tap **Start** to map, then **Stop** to save the walking path and fitted walls on the phone. The latest completed walk replaces the previous walk. Coordinates are relative to the starting point. Wall heights in the view are illustrative.

A possible doorway marker requires two aligned wall segments, repeated longer returns in the gap, and a recorded crossing. A possible desk/table marker requires four independently supported sides of a furniture-sized rectangle with echoes taken from outside it. These are shape hypotheses. A single-height scan cannot determine the object's height or distinguish a desk from a table or cabinet.

The 3D and model checklist tracks field validation, motion drift and offline sound classification on both platforms. [Roadmap](ROADMAP.md)

## App previews

[![YEAPPS WhaleSense video cover](docs/examples/measured-walk/yeapps-cover.jpg)](docs/examples/measured-walk/README.md)

The 32-second example shows two simulated object detections followed by a recorded walk. The walk starts at 0:21 and ends with 26 measured echoes and no object markers. [Open the video and screenshot gallery](docs/examples/measured-walk/README.md)

The 21-second detector demo shows a 1.50 × 0.90 m furniture footprint at 0:08 and a 0.90 m doorway at 0:17. [Watch the simulated detections](docs/previews/acoustic-objects.mp4)

Illustrated interface previews using synthetic measurements. The Android view shows stationary echo ranges. The iOS view shows a walking path and a wall segment.

| Android 17 | iOS |
| --- | --- |
| <img src="docs/previews/android-17.png" width="270" alt="Android sonar map with two range rings and a Stop button"> | <img src="docs/previews/ios.png" width="270" alt="iOS sonar map with a walking path, wall segment, echo rings, and a Stop button"> |

## Android

Open the android directory in Android Studio with SDK platform 37 installed, or run Gradle 9.3.1 from that directory with JDK 17.

    gradle assembleDebug
    gradle bundleRelease

The minimum Android API level is 27. Sign release builds with your own signing credentials outside the repository.

## iOS

On macOS, install Xcode, XcodeGen, and J2ObjC. Set J2OBJC_HOME to the extracted distribution and run:

    bash ios/Build.sh

The script builds an unsigned device application. For distribution, select your own team and bundle identifier in Xcode.

## Data

Room scans are retained locally by the app. The repository contains source code, the classifier model, synthetic unit checks, and dependency notices.
