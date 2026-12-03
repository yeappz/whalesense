# WhaleSense

Offline acoustic ranging with a 3D echo view and estimated walking trail.

## Hugging Face model preview

[WhaleSense-EchoNet on Hugging Face](https://huggingface.co/yeapps/WhaleSense-EchoNet)

The preview package contains a model card and a local inference example. Weights and evaluation measurements are reserved for a later release. Access depends on the repository visibility; this is not a public weights-release announcement.

## Current sources

Android 1.37 source uses the Kotlin implementation in `android/src/main`, with EchoNet, a relative 1 m grid, heading marker, and Start/Stop recording. Stop flushes the recording and creates a second app-private copy. The latest saved recording reopens on launch. Long trails retain their starting point when display samples are reduced. Echo cells are hypotheses, not verified objects or a navigation guarantee.

iOS source uses the existing native audio and shared Java acoustic core, with a SceneKit view, camera controls, complete stored paths, per-walk snapshots and automatic checkpoints. It does not yet use the Android EchoNet pipeline. The Java core checks pass; the Objective-C/SceneKit app requires compilation and runtime validation in Xcode on macOS.

No camera, GPS or cloud processing is used. The reference grid is not a measured floor. Step distance and heading remain estimates.

### Spoken echo feedback

Android 1.37 adds offline spoken echo estimates and optional vibration. Alerts require repeated consistent live ranges and are rate-limited. Valid alerts say “Echo distance approximately … meters.” Missing returns say “No reliable echo.” Brief dropouts do not erase recent consistent evidence. They do not label a safe route or infer left/right from mono audio. Sonar output is muted during feedback and its capture samples are discarded before normal sensing resumes. Voice and Vibration controls are independent. A local US English system voice is required; a network-only voice is rejected.

Android source compilation and alert-policy checks pass. Voice and vibration output were confirmed on a physical Android device in the preceding build. That confirmation does not validate range accuracy or safe navigation. iOS now labels echo estimates and missing returns explicitly; spoken iOS and wearable feedback remain unimplemented. The iOS build requires Xcode validation.

## Latest app screenshots and video

[![Watch the five-minute WhaleSense tour](docs/previews/latest/tour-cover.png)](https://github.com/yeappz/whalesense/raw/refs/heads/main/docs/previews/latest/whalesense-male-walkthrough.mp4)

**[Play or download the five-minute tour](https://github.com/yeappz/whalesense/raw/refs/heads/main/docs/previews/latest/whalesense-male-walkthrough.mp4)** — YEAPPS opening and logo, male US English synthesized narration, short synchronized on-screen captions, original animated illustrations on an orange, blue and black background. It explains the original idea, current features, limitations, and planned improvements. [Download subtitles](docs/previews/latest/whalesense-walkthrough.en-US.srt).

The latest captured screen is Idle and shows 78 steps and 1,698 echo cells. Its displayed Left 16.7 m is unverified. The tour does not demonstrate verified objects, safe navigation, or a reconstructed room. No new scan was run for this video.

| Latest displayed path | Earlier recording view |
| --- | --- |
| <img src="docs/previews/latest/latest-map.png" width="300" alt="Latest Android screen with a visible estimated trail and echo cells"> | <img src="docs/previews/latest/recording.png" width="300" alt="Earlier Android recording screen"> |

[Alternate map view](docs/previews/latest/map-view.png)

These are captures of the Android prototype, not runtime validation of every supported platform. The walkthrough illustrates product behavior and future uses; it does not represent five minutes of new scanning. System status details were cropped. No microphone audio, raw scans, signing material, or test files are included in this media update.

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

On macOS, install Xcode, XcodeGen, and J2ObjC. Set J2OBJC_HOME to the extracted distribution and run:

    bash ios/Build.sh

The script builds an unsigned device application. For distribution, select your own team and bundle identifier in Xcode.

## Data

Room scans are retained locally by the app. The repository contains source code, the classifier model, synthetic unit checks, and dependency notices.
