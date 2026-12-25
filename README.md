# WhaleSense 1.10

Offline acoustic ranging for Android 17 and iPhone. EchoNet WS98 uses a local calibration profile to check echo candidates before the scanner reports a distance.

[Android build](android/) · [iPhone build](ios/) · [EchoNet interface](https://huggingface.co/yeapps/WhaleSense-EchoNet)

## Scan

1. Use a familiar spot and low media volume. Short sweeps may be audible. Keep the microphone and speaker clear.
2. Tap **Start** and grant microphone access. Hold still during each sweep and turn between readings when prompted. The automatic profile uses eight different views.
3. A ring indicates an estimated distance with unknown direction. Two supported estimates within 15 cm at a similar heading produce a repeated reading.
4. Tap **Stop**. Open **Analytics & History** for local readings, or **System Status** to check EchoNet.

An unclear echo can still mean an obstacle is present. Treat this preview as an experiment. Do not rely on it to decide where to walk.

## How the scanner works

The speaker emits 4 ms chirps at 12–16, 16–20 and 18–21 kHz. The microphone records at 48 kHz. A complex matched filter aligns each response to its direct arrival. Calibration captures the device's persistent response and noise.

The physical detector proposes an echo lag. WS98 examines the normalized amplitude and the magnitude left after subtracting the complex reference. It runs once per band for the full measurement and each of four time blocks. The model receives 15 tensors of shape [1, 2, 781]. Support must reach 0.5 in two bands in the aggregate and at least three time blocks. EchoNet can withhold a reading. It cannot override a calibration veto or invent a distance.

Time of flight sets the distance at an assumed 343 m/s. The nominal search interval is 0.5–3 m. The Android manual, mapping and deep range tools use the same model gate. Single-band movement warnings and calibration diagnostics are separate signal-processing tools.

## Private build input

Both targets require the same privately supplied `EchoNet-WS98.onnx` file. Set `WHALESENSE_MODEL_DIR` to a folder outside this checkout. The build validates a pinned SHA-256 digest. Missing or incorrect parameters stop the build. If the runtime cannot load or evaluate the model, scanning stops with an error.

ONNX Runtime 1.22.0 runs locally on the CPU. Dependency installation may require internet access on the build machine. Scanning requires no model download, camera, GPS or cloud account.

Only source and the interface documentation are published. Built apps contain recoverable model parameters. Keep installers, archives and device data private. Android manual test recordings stay in private app storage. The iPhone preview stores its calibration and recent summaries locally and keeps microphone samples in memory.

## Validation

The bundled checks use generated signals and require no private walks or handset recordings. The WS98 candidate was trained on simulated examples. These tests cannot establish physical ranging accuracy or safe passage.

[License](LICENSE)
