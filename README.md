# WhaleSense

Offline acoustic ranging with a 3D echo view and estimated walking trail.

## Hugging Face model preview

[WhaleSense-EchoNet on Hugging Face](https://huggingface.co/yeapps/WhaleSense-EchoNet)

Download [EchoNet 0.22](https://huggingface.co/yeapps/WhaleSense-EchoNet/tree/main/echonet022) and place it at `models/echonet022/echonet022.onnx` before building either app. Both builds check its SHA-256 and bundle the weights for offline inference.

## Current sources

Android 1.41 source uses the Kotlin implementation in `android/src/main`, with EchoNet 0.22, a relative 1 m grid, heading marker, and Start/Stop recording. Stop flushes the recording and creates a second app-private copy. The latest saved recording reopens on launch. Long trails retain their starting point when display samples are reduced. Echo cells are hypotheses, not verified objects or a navigation guarantee.

iOS source uses the existing native audio and shared Java acoustic core, with a SceneKit view, camera controls, complete stored paths, per-walk snapshots and automatic checkpoints. At 48 kHz the app runs EchoNet 0.22 on its serial processing queue. The classic detector handles 44.1 kHz and model errors. The Java core checks pass; the Objective-C/SceneKit app requires compilation and runtime validation in Xcode on macOS.

No camera, GPS or cloud processing is used. The reference grid is not a measured floor. Step distance and heading remain estimates.

### Spoken echo feedback

Android includes offline spoken echo estimates and optional vibration. Alerts require repeated consistent live ranges and are rate-limited. Valid alerts say “Echo distance approximately … meters.” Missing returns say “No reliable echo.” Brief dropouts do not erase recent consistent evidence. They do not label a safe route or infer left/right from mono audio. Sonar output is muted during feedback and its capture samples are discarded before normal sensing resumes. Voice and Vibration controls are independent. A local US English system voice is required; a network-only voice is rejected.

Voice and vibration output were confirmed on an earlier Android build. That confirmation does not validate range accuracy or safe navigation. iOS now labels echo estimates and missing returns explicitly; spoken iOS and wearable feedback remain unimplemented. The iOS build requires Xcode validation.

## EchoNet 0.22

![WhaleSense logo](docs/previews/echonet022/WhaleSense-logo.png)

[![Watch the EchoNet 0.22 video](docs/previews/echonet022/EchoNet-022-Whats-Improved.png)](https://raw.githubusercontent.com/yeappz/whalesense/main/docs/previews/echonet022/WhaleSense-EchoNet022-Original-Updated.mp4)

[Play the EchoNet 0.22 video](https://raw.githubusercontent.com/yeappz/whalesense/main/docs/previews/echonet022/WhaleSense-EchoNet022-Original-Updated.mp4)

On the nominal simulation, readings within 10 cm rose from **92.60% to 99.39%** compared with the simple threshold baseline. Observed false returns fell from **6.39% to 0%**. The hard simulation reached **99.34% within 10 cm**. Real-phone accuracy remains unverified. [Evaluation report](models/echonet022/evaluation.json) | [Hugging Face model](https://huggingface.co/yeapps/WhaleSense-EchoNet)

## Latest app screenshots

| Latest displayed path | Earlier recording view |
| --- | --- |
| <img src="docs/previews/latest/latest-map.png" width="300" alt="Latest Android screen with a visible estimated trail and echo cells"> | <img src="docs/previews/latest/recording.png" width="300" alt="Earlier Android recording screen"> |

[Alternate map view](docs/previews/latest/map-view.png)

These are captures of the Android prototype, not runtime validation of every supported platform. System status details were cropped. No microphone audio, raw scans, signing material, or test files are included in this media update.

## Earlier previews

[![YEAPPS WhaleSense video cover](docs/examples/measured-walk/yeapps-cover.jpg)](docs/examples/measured-walk/README.md)

The 32-second example shows two simulated object detections followed by a recorded walk. The walk starts at 0:21 and ends with 26 measured echoes and no object markers. [Open the video and screenshot gallery](docs/examples/measured-walk/README.md)

The 21-second detector demo shows a 1.50 × 0.90 m furniture footprint at 0:08 and a 0.90 m doorway at 0:17. [Watch the simulated detections](docs/previews/acoustic-objects.mp4)

Illustrated interface previews using synthetic measurements. The Android view shows stationary echo ranges. The iOS view shows a walking path and a wall segment.

| Android 17 | iOS |
| --- | --- |
| <img src="docs/previews/android-17.png" width="270" alt="Android sonar map with two range rings and a Stop button"> | <img src="docs/previews/ios.png" width="270" alt="iOS sonar map with a walking path, wall segment, echo rings, and a Stop button"> |

## Android

Open the android directory in Android Studio with SDK platform 37.2 and build tools 37.0.0 installed, or run Gradle 9.8.2 from that directory with JDK 21. The application targets API 37 and supports API 27 onward.

    gradle assembleDebug
    gradle bundleRelease

The minimum Android API level is 27. Sign release builds with your own signing credentials outside the repository.

## iOS

On macOS, install Xcode, XcodeGen, CocoaPods, and J2ObjC. Set J2OBJC_HOME to the extracted distribution and run:

    bash ios/Build.sh

The script builds an unsigned device application. For distribution, select your own team and bundle identifier in Xcode.

## Data

Android keeps bounded diagnostic correlation profiles in app-private storage. They are excluded from device backup and are never uploaded by the app. Both platforms use approximations of speaker-to-microphone leakage for this integration. Physical range accuracy requires validation on each device.

Room scans are retained locally by the app. The repository contains source code, synthetic unit checks, and dependency notices.
