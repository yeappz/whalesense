#!/bin/bash
# Yeapps code
set -eu
cd "$(dirname "$0")"
: "${J2OBJC_HOME:?Set J2OBJC_HOME to the extracted J2ObjC distribution}"
command -v xcodegen >/dev/null
mkdir -p generated
core=../src/com/whalesense
"$J2OBJC_HOME/j2objc" -use-arc -d generated "$core/EchoSonar.java" "$core/StationaryEchoes.java" "$core/WalkTrace.java" "$core/EchoSurvey.java" "$core/StepOdometry.java" "$core/LiveWallMap.java" "$core/EchoCorrection.java" "$core/AcousticObjects.java" ScanSession.java
xcodegen generate
xcodebuild -project WhaleSense.xcodeproj -scheme WhaleSense -configuration Release -destination 'generic/platform=iOS' J2OBJC_HOME="$J2OBJC_HOME" CODE_SIGNING_ALLOWED=NO build
