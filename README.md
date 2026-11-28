# WhaleSense

Offline acoustic ranging and room mapping for Android and iOS. The map displays measured ranges and walking estimates. Start and Stop control the microphone and sonar.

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
