# WhaleSense roadmap

WhaleSense uses the phone speaker, microphone and motion sensors. The mapping work below keeps one Start/Stop control and runs offline without a camera or GPS.

## 3D acoustic map

- [x] Fit a furniture-sized footprint from four supported sides. Draw it once as a possible desk/table and keep unrelated walls visible.
- [x] Mark a possible doorway when two wall ends, longer echoes through the gap and a recorded crossing agree. Both marker types have repeatable tests with simulated ranges. [3D replay](docs/previews/acoustic-objects.mp4)
- [ ] Validate in measured rooms. Compare predicted corners and opening widths with tape measurements. Count missed objects and false markers, including empty corners, cabinets and closed doors.
- [ ] Measure path drift on an out-and-back walk. Test whether revisiting a wall improves the path estimate and whether the map retracts an incorrect match.
- [ ] Test which heights the phone can resolve using returns collected at known elevations. Keep heights illustrative wherever the measurements leave them uncertain.
- [ ] Run the same replay on Android 17 and on an iPhone using an Xcode build. Check marker position, Start/Stop, saved-map restoration and update latency on each device.

## Models and detection

- [x] Bundle the offline EfficientAT `dymn04_as` sound classifier for Android. The room-object detector uses echo geometry independently of sound labels.
- [ ] Establish an ambient sound baseline using labeled recordings from held-out sessions. Report per-class precision and recall, including bird versus crow, handclaps and background noise.
- [ ] Run the same sound model and preprocessing on iOS. Compare Android and iOS outputs on identical PCM clips and measure latency and peak memory on both phones.
- [ ] Evaluate a learned echo classifier against the geometry detector on the same held-out rooms. Include desks, tables, cabinets, doorways and empty space. Measure false positives and how often the classifier abstains before enabling any more specific label.
- [ ] Test sound classification while sonar is active. Compare against sonar-off results and count false labels caused by the phone's chirps.
