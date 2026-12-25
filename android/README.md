# WhaleSense for Android 17

Open this directory in Android Studio with JDK 21, Gradle 9.8.2, Android SDK platform 37.2 and Build Tools 37.0.0. The project targets API 37 and supports API 26 and above.

## Build with private weights

Place the original WS98 export in a private folder outside the checkout named by the environment variable below. The file must be called `EchoNet-WS98.onnx`. The build copies only that file into the generated assets directory. It verifies the checksum before packaging. Use local signing settings outside the checkout.

```powershell
$env:WHALESENSE_MODEL_DIR = Read-Host 'Private model directory'
gradle --no-build-cache assembleRelease
```

The normal release task produces an unsigned APK. The application ID is `com.whalesense.app`. An update to an existing installation requires the original signing certificate. Do not publish the APK or AAB. Both contain the model.

## Standalone Windows build and integration checks

The optional Python 3.10+ build script uses the same source files. Set these environment variables to local paths and put the JDK on PATH.

| Variable | Value |
| --- | --- |
| WHALESENSE_MODEL_DIR | Private directory containing the approved WS98 export |
| WS_JAR | Android SDK android.jar |
| WS_TOOLS | Build Tools 37.0.0 directory |
| WS_KT | Gradle 9.8.2 lib directory with the Kotlin compiler and standard library |
| WS_ORT | [Android runtime 1.22.0 AAR](https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar) |
| WS_ORT_JVM | [Desktop runtime 1.22.0 JAR](https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.22.0/onnxruntime-1.22.0.jar) for tests |
| WS_TEST_JAVA | Optional Java executable for the native desktop inference runtime |

```powershell
python build.py --test
```

The tests run the same Kotlin inference code with the private ONNX export. They exercise checksum rejection, a broad residual, multi-band and temporal agreement, repeated 1 m and 2 m synthetic reflections, silence and a 40-chirp manual profile. The unsigned local file is `build/aligned.apk`.

Grant microphone access only when ready. The scanner stays offline. Use System Status to see whether WS98 is ready or has supported a range. Android manual recording is a separate local tool.
