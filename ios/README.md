# WhaleSense for iPhone

Use a Mac with Xcode 15 or later, CocoaPods and an installed iOS SDK. The iOS deployment target is 17.0. Install dependencies once from this directory. The app uses the CPU version of ONNX Runtime 1.22.0 offline.

## Private model and local build

Copy the approved `EchoNet-WS98.onnx` privately to a folder outside the checkout on the Mac. The script phase verifies its SHA-256 checksum before copying it into the app. A missing file or mismatched model stops the build.

```sh
set -eu
printf 'Private model directory  '
IFS= read -r WHALESENSE_MODEL_DIR
export WHALESENSE_MODEL_DIR
test -f "$WHALESENSE_MODEL_DIR/EchoNet-WS98.onnx"
pod install
xcodebuild -workspace WhaleSense.xcworkspace -scheme WhaleSense -configuration Debug \
  -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
  WHALESENSE_MODEL_DIR="$WHALESENSE_MODEL_DIR" CODE_SIGNING_ALLOWED=NO build
```

To run on a device, open the generated workspace. Select a local signing team and a bundle identifier you control. Pass the same model directory as a user-defined build setting using a local xcconfig outside version control. Do not commit signing settings, local paths, built apps or archives.

## Check the detector

```sh
set -eu
out="$(mktemp -d)"
xcrun clang -Wall -Wextra -Werror -O2 -std=c11 WhaleSense/Echo.c Tests/RangeTest.c -lm -o "$out/test-range"
"$out/test-range"
```

The C executable checks the physical detector and model consensus rules with generated data. It does not run the Objective-C runtime bridge. Physical acoustic tests require a supported iPhone.

## Operating limits

Use the built-in speaker and microphone. The app requests 48 kHz and checks the actual route. Keep the volume low and steady. The scanner uses motion to compare orientations and EchoNet to check a candidate across bands and time. A ring estimates range without assigning a direction. No reading can establish that a path is clear.

System Status reports the WS98 state. The app keeps calibration and up to 50 summaries on the device. Audio stops on Stop, interruption or backgrounding.
