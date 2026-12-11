#!/bin/bash
# Yeapps code
set -eu
cd "$(dirname "$0")"
: "${J2OBJC_HOME:?Set J2OBJC_HOME to the extracted J2ObjC distribution}"
command -v xcodegen >/dev/null
command -v pod >/dev/null
model=../models/echonet022/echonet022.onnx
expected=14720169c32a8a0814112220742aa11ad4b0c5be2736d7a8eb8ba13693255fca
printf '%s  %s\n' "$expected" "$model" | shasum -a 256 -c
mkdir -p generated
core=../src/com/whalesense
"$J2OBJC_HOME/j2objc" -use-arc -d generated "$core/EchoSonar.java" "$core/EchoNet022.java" "$core/StationaryEchoes.java" "$core/WalkTrace.java" "$core/EchoSurvey.java" "$core/StepOdometry.java" "$core/LiveWallMap.java" "$core/EchoCorrection.java" "$core/AcousticObjects.java" ScanSession.java
xcodegen generate
pod install
xcodebuild -workspace WhaleSense.xcworkspace -scheme WhaleSense -configuration Release -destination 'generic/platform=iOS' J2OBJC_HOME="$J2OBJC_HOME" CODE_SIGNING_ALLOWED=NO build
