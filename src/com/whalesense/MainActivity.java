// Yeapps code
package com.whalesense;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.FrameLayout;
import com.whalesense.audio.SourceScan;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONException;

public final class MainActivity extends Activity {
    private static final int BACK = 0xff081420, CARD = 0xff102437, LINE = 0xff234257;
    private static final int INK = 0xffecf8fb, MUTED = 0xffa1bbca, MINT = 0xff64f1db, SKY = 0xff8ec9ff;
    private static final int MIC_PERMISSION = 1;
    private static final int WALK_SOUNDINGS = 192;
    private static final int LANDMARK_LIMIT = 48;
    private static final long MAP_ECHO_HOLD_MS = 1400;
    private static final long DIRECTION_AGE_NS = 2_000_000_000L;
    private static final double[][] NO_WALLS = new double[0][];
    private ScopeView scope;
    private RoomMapView roomMap;
    private FrameLayout display;
    private TextView input, echo, echoNote, bearing, bearingNote, sounds;
    private Button listenButton, sonarButton;
    private Button locateButton, mapButton, measureButton, cancelButton, nightButton, walkButton, retraceButton;
    private Button markButton, perspectiveButton, mapScanButton, quickWallButton;
    private Button startStopButton;
    private LinearLayout surveyPanel;
    private LinearLayout landmarkActions;
    private TextView surveyNote, mapEchoNote;
    private final Handler ui = new Handler();
    private final Runnable checkTimeout = this::surveyTimeout;
    private final Runnable quickWallTimeout = () -> pauseQuickWall("Retry same position");
    private final Runnable expirePin = this::updateScope;
    private final Runnable expireMapEcho = this::updateMapEcho;
    private final Runnable expireDirection = this::updateSimpleMap;
    private final Runnable expireStationaryEchoes = this::updateSimpleMap;
    private final StationaryEchoes stationaryEchoes = new StationaryEchoes();
    private AudioPipeline pipeline;
    private SharedPreferences preferences;
    private boolean clean, pairSwapped, listening, pinging, stopping, sonarFailed;
    private boolean showMap, night, pendingMap, effectsOff, solving, pinAtOrigin;
    private boolean pendingWalk, viewWalk, retracing, fittingWalk, walkSonarStopped;
    private boolean perspective, pendingMapScan;
    private boolean simpleUi, savedWalkAligned, savedWalkFromMark, walkAligned;
    private boolean viewStationary;
    private double[] savedStationary = new double[0];
    private double[] lastStationaryReadings = new double[0];
    private final WallRegistration.OriginEcho originEcho = new WallRegistration.OriginEcho();
    private double walkFrameAngle = Double.NaN;
    private WallRegistration.Status walkWallStatus = WallRegistration.Status.UNCERTAIN;
    private int lastFitPoints;
    private double[][] localWalkWalls = NO_WALLS;
    private String surveyMessage = "", bearingState = "Mic off", pinLabel, surveySound;
    private SurveyPose pose;
    private SurveySession survey;
    private SurveySession.Mode surveyMode;
    private QuickWallCapture quickWall;
    private QuickWallSweep.Fit quickWallFit;
    private WallRegistration.Result savedRegistration;
    private boolean viewQuickWall;
    private double quickWallHeading = Double.NaN;
    private double[] savedEcho, savedWall;
    private WalkTrace walk;
    private WalkTrace savedWalkTrace, pendingFit, lastFit;
    private int lastFitRevision = -1;
    private final ExecutorService wallFitter = Executors.newSingleThreadExecutor();
    private StepOdometry odometry;
    private double stride, walkHeading = Double.NaN;
    private double[] walkedX, walkedY, walkedEcho, walkedEchoX, walkedEchoY, walkedEchoRanges;
    private double[][] walkedWalls = NO_WALLS, walkWalls = NO_WALLS;
    private AcousticObjects.Candidate[] walkObjects = AcousticObjects.NONE, savedObjects = AcousticObjects.NONE;
    private EchoCorrection correction = new EchoCorrection();
    private final List<FloorLandmark> walkMarks = new ArrayList<>(), savedMarks = new ArrayList<>();
    private FloorLandmark.Kind placing;
    private long headingLoss;
    private String walkStatus = "";
    private String mapScanIssue = "";
    private double recentMapEcho = Double.NaN;
    private long recentMapEchoUntil;
    private SourceScan.Estimate pin;
    private double surveyHeading = Double.NaN, pinHeading = Double.NaN, pinLevel;
    private long pinUntil, latestDetectionTime;
    private List<OfflineClassifier.Detection> latestDetections = Collections.emptyList();
    private double spacing, range = Double.NaN, angle = Double.NaN;
    private int generation, sonarSession;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        preferences = getSharedPreferences("settings", MODE_PRIVATE);
        clean = preferences.getBoolean("clean", false);
        pairSwapped = preferences.getBoolean("swap", false);
        spacing = preferences.getFloat("spacing", 0);
        night = preferences.getBoolean("night", false);
        perspective = preferences.getBoolean("mapPerspective", true);
        stride = preferences.getFloat("stride", .60f);
        pose = new SurveyPose(this, this::poseChanged);
        restoreMap();
        restoreWalk();
        restoreQuickWall();
        restoreStationary();
        savedWalkAligned = preferences.getBoolean("walkAligned", false);
        savedWalkFromMark = preferences.getBoolean("walkFromMark", quickWallFit != null && preferences.contains("walkAligned"));
        registerSavedWalk();
        createScreen();
        createSonarScreen();
        restoreObjects();
        applyNight();
        updateButtons();
    }

    private void createSonarScreen() {
        simpleUi = true;
        showMap = true;
        LinearLayout page = vertical();
        page.setBackgroundColor(BACK);
        page.setPadding(dp(14), dp(12), dp(14), dp(12));
        ((ViewGroup) roomMap.getParent()).removeView(roomMap);
        roomMap.setVisibility(View.VISIBLE);
        page.addView(roomMap, new LinearLayout.LayoutParams(-1, 0, 1));
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            page.setOnApplyWindowInsetsListener((view, insets) -> {
                view.setPadding(dp(14) + insets.getSystemWindowInsetLeft(), dp(12) + insets.getSystemWindowInsetTop(),
                        dp(14) + insets.getSystemWindowInsetRight(), dp(12) + insets.getSystemWindowInsetBottom());
                return insets;
            });
        }
        startStopButton = button("Start", true, this::toggleSimpleScan);
        page.addView(startStopButton, block(56, 12));
        setContentView(page);
    }

    private void toggleSimpleScan() {
        if (stopping) return;
        if (walk != null || pipeline != null || pendingWalk) {
            if (walk != null && pipeline == null) finishWalk("Walk saved");
            stopCapture();
            pendingWalk = false;
            updateButtons();
            return;
        }
        surveyMessage = "";
        stationaryEchoes.clear();
        pendingWalk = true;
        toggleListening();
        updateButtons();
    }

    private void createScreen() {
        ScrollView scroller = new ScrollView(this);
        scroller.setFillViewport(true);
        scroller.setBackgroundColor(BACK);
        setContentView(scroller);
        LinearLayout page = vertical();
        page.setPadding(dp(18), dp(12), dp(18), dp(14));
        scroller.addView(page);

        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.whalesense);
        logo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        header.addView(logo, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout titleBlock = vertical();
        titleBlock.setPadding(dp(10), 0, 0, 0);
        header.addView(titleBlock, weight());
        titleBlock.addView(text("WhaleSense", 26, INK, true));
        input = text("Mic off", 13, MUTED, false);
        titleBlock.addView(input);
        nightButton = button("Night", false, this::toggleNight);
        header.addView(nightButton, new LinearLayout.LayoutParams(dp(76), dp(40)));
        page.addView(header, block(58, 0));

        scope = new ScopeView(this);
        scope.setBackground(surface(CARD, LINE, 22));
        scope.setContentDescription("Acoustic scope. Measurements are listed below.");
        display = new FrameLayout(this);
        display.addView(scope, new FrameLayout.LayoutParams(-1, -1));
        roomMap = new RoomMapView(this);
        roomMap.setVisibility(View.GONE);
        display.addView(roomMap, new FrameLayout.LayoutParams(-1, -1));
        page.addView(display, block(250, 10));

        LinearLayout views = horizontal();
        locateButton = button("Locate", false, this::chooseSound);
        mapButton = button("Room map", false, this::toggleMap);
        perspectiveButton = button("Plan", false, this::togglePerspective);
        views.addView(locateButton, weight());
        LinearLayout.LayoutParams mapParams = weight();
        mapParams.leftMargin = dp(8);
        views.addView(mapButton, mapParams);
        LinearLayout.LayoutParams viewParams = weight();
        viewParams.leftMargin = dp(8);
        views.addView(perspectiveButton, viewParams);
        page.addView(views, block(48, 7));

        surveyPanel = panel();
        surveyNote = text("", 14, INK, false);
        surveyNote.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        surveyPanel.addView(surveyNote);
        mapEchoNote = text("", 14, MINT, true);
        surveyPanel.addView(mapEchoNote);
        LinearLayout surveyActions = horizontal();
        measureButton = button("Measure", true, this::measurePressed);
        cancelButton = button("Cancel", false, this::cancelMapSurvey);
        walkButton = button("Walk map", false, this::walkPressed);
        quickWallButton = button("Quick wall", false, this::openQuickWall);
        retraceButton = button("Retrace", false, this::toggleRetrace);
        markButton = button("Mark", false, this::markPressed);
        mapScanButton = button("Scan", false, this::scanFromMap);
        surveyActions.addView(measureButton, weight());
        LinearLayout.LayoutParams cancelParams = weight();
        cancelParams.leftMargin = dp(8);
        surveyActions.addView(cancelButton, cancelParams);
        LinearLayout.LayoutParams walkParams = weight();
        walkParams.leftMargin = dp(8);
        surveyActions.addView(walkButton, walkParams);
        LinearLayout.LayoutParams quickParams = weight();
        quickParams.leftMargin = dp(8);
        surveyActions.addView(quickWallButton, quickParams);
        landmarkActions = horizontal();
        landmarkActions.addView(retraceButton, weight());
        LinearLayout.LayoutParams markParams = weight();
        markParams.leftMargin = dp(8);
        landmarkActions.addView(markButton, markParams);
        LinearLayout.LayoutParams scanParams = weight();
        scanParams.leftMargin = dp(8);
        landmarkActions.addView(mapScanButton, scanParams);
        surveyPanel.addView(surveyActions, block(-2, 6));
        surveyPanel.addView(landmarkActions, block(-2, 6));
        page.addView(surveyPanel, block(-2, 8));

        LinearLayout measures = horizontal();
        LinearLayout echoCard = panel();
        echoCard.addView(text("Echo range", 13, MINT, true));
        echo = text("—", 25, INK, true);
        echoCard.addView(echo);
        echoNote = text("Sonar off", 12, MUTED, false);
        echoCard.addView(echoNote);
        measures.addView(echoCard, weight());
        LinearLayout bearingCard = panel();
        bearingCard.addView(text("Direction", 13, SKY, true));
        bearing = text("—", 25, INK, true);
        bearingCard.addView(bearing);
        bearingNote = text("Mic off", 12, MUTED, false);
        bearingCard.addView(bearingNote);
        LinearLayout.LayoutParams right = weight();
        right.leftMargin = dp(8);
        measures.addView(bearingCard, right);
        page.addView(measures, block(-2, 10));

        LinearLayout soundCard = panel();
        soundCard.addView(text("Sound ID", 13, MINT, true));
        sounds = text("Mic off", 16, INK, false);
        sounds.setPadding(0, dp(4), 0, 0);
        sounds.setMinHeight(dp(30));
        soundCard.addView(sounds);
        page.addView(soundCard, block(-2, 8));

        LinearLayout action = horizontal();
        listenButton = button("Listen", true, this::toggleListening);
        sonarButton = button("Sonar", false, this::toggleSonar);
        action.addView(listenButton, weight());
        LinearLayout.LayoutParams sonarParams = weight();
        sonarParams.leftMargin = dp(8);
        action.addView(sonarButton, sonarParams);
        page.addView(action, block(50, 12));

        LinearLayout tools = horizontal();
        tools.setGravity(Gravity.CENTER_VERTICAL);
        Switch filter = new Switch(this);
        filter.setText("Clean audio");
        filter.setTextColor(MUTED);
        filter.setChecked(clean);
        filter.setOnCheckedChangeListener((view, checked) -> {
            clean = checked;
            preferences.edit().putBoolean("clean", clean).apply();
            if (pipeline != null) pipeline.clean(clean);
        });
        tools.addView(filter, weight());
        Button calibration = button("Mic pair", false, this::configurePair);
        LinearLayout.LayoutParams calParams = new LinearLayout.LayoutParams(dp(108), dp(43));
        calParams.leftMargin = dp(16);
        tools.addView(calibration, calParams);
        page.addView(tools, block(48, 8));
        updateScope();
    }

    private void toggleListening() {
        if (pipeline != null) { stopCapture(); return; }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION);
        } else startCapture();
    }

    private void startCapture() {
        if (pipeline != null || isFinishing()) return;
        stopping = false;
        sonarFailed = false;
        int id = ++generation;
        input.setText("Opening mic");
        sounds.setText("Loading model");
        pipeline = new AudioPipeline(this, new AudioPipeline.Listener() {
            @Override public void input(int rate, int channels, boolean raw, boolean effectState) {
                post(id, () -> {
                    listening = true;
                    effectsOff = effectState;
                    String source = raw ? "Raw PCM" : "Mic PCM";
                    input.setText(String.format(Locale.US, "%s · %.1f kHz · %s%s", source, rate / 1000.0,
                            channels == 2 ? "Stereo" : "Mono", effectState ? "" : " · FX"));
                    if (pendingMap) {
                        pendingMap = false;
                        beginSurvey(SurveySession.Mode.ECHO, null);
                    }
                    if (pendingWalk) {
                        pendingWalk = false;
                        beginWalk();
                    }
                    if (pendingMapScan) {
                        pendingMapScan = false;
                        if (showMap && walk == null && survey == null && quickWall == null) setSonar(true);
                    }
                    updateButtons();
                });
            }
            @Override public void model(String status, List<OfflineClassifier.Detection> labels, double db,
                                        boolean clipped, long endNanos) {
                post(id, () -> receiveSound(status, labels, db, clipped, endNanos));
            }
            @Override public void bearing(PassiveDsp.Bearing estimate, String status) {
                post(id, () -> renderBearing(estimate, status));
            }
            @Override public void echo(EchoSonar.Estimate estimate, String status, int session, long capturedNanos) {
                post(id, () -> { if (session == sonarSession) renderEcho(estimate, status, capturedNanos); });
            }
            @Override public void finished(String error) {
                runOnUiThread(() -> {
                    if (id != generation || isDestroyed()) return;
                    pipeline = null;
                    stopping = false;
                    listening = pinging = false;
                    clearRecentMapEcho();
                    if (quickWall != null && quickWall.collecting()) pauseQuickWall("Mic paused · Retry");
                    if (pendingMapScan && error != null) mapScanIssue = error;
                    if (simpleUi && error != null) surveyMessage = error;
                    pendingMapScan = false;
                    pendingWalk = false;
                    range = angle = Double.NaN;
                    latestDetections = Collections.emptyList();
                    pinAtOrigin = false;
                    bearingState = "Mic off";
                    if (walk != null) finishWalk("Audio paused · Walk saved");
                    pauseSurvey(error == null ? "Paused · same mark" : error);
                    input.setText(error == null ? "Mic off" : error);
                    sounds.setText("Mic off");
                    bearing.setText("—");
                    bearingNote.setText("Mic off");
                    echo.setText("—");
                    echoNote.setText("Sonar off");
                    updateButtons();
                });
            }
        }, clean, spacing, pairSwapped, simpleUi);
        pipeline.start();
        updateButtons();
    }

    private void post(int id, Runnable action) {
        runOnUiThread(() -> { if (id == generation && !stopping && !isDestroyed()) action.run(); });
    }

    private void stopCapture() {
        pendingMapScan = false;
        clearRecentMapEcho();
        if (pipeline == null) return;
        stopping = true;
        if (quickWall != null && quickWall.collecting()) pauseQuickWall("Mic paused · Retry");
        if (walk != null) finishWalk("Walk saved");
        pendingWalk = false;
        pauseSurvey("Paused · same mark");
        pipeline.close();
        listening = pinging = false;
        pinAtOrigin = false;
        range = angle = Double.NaN;
        updateButtons();
    }

    private void toggleSonar() {
        if (!listening || sonarFailed || pipeline == null || survey != null || walk != null || quickWall != null) return;
        setSonar(!pinging);
    }

    private void scanFromMap() {
        if (!showMap || walk != null || survey != null || quickWall != null
                || pendingMap || pendingWalk || stopping || sonarFailed) return;
        if (listening) {
            setSonar(!pinging);
        } else {
            pendingMapScan = true;
            mapScanIssue = "";
            if (pipeline == null) toggleListening();
            updateSurvey();
        }
    }

    private void setSonar(boolean enabled) {
        if (pipeline == null || pinging == enabled) return;
        pinging = enabled;
        mapScanIssue = "";
        clearRecentMapEcho();
        sonarSession = pipeline.sonar(enabled, walk != null || showMap && survey == null,
                quickWall != null || simpleUi && walk != null);
        range = Double.NaN;
        echo.setText("—");
        echoNote.setText(pinging ? "Scanning" : "Sonar off");
        updateButtons();
    }

    private void renderEcho(EchoSonar.Estimate estimate, String status, long capturedNanos) {
        if (!pinging) return;
        range = estimate == null ? Double.NaN : estimate.rangeMetres;
        if (showMap && survey == null && Double.isFinite(range)) {
            recentMapEcho = range;
            recentMapEchoUntil = SystemClock.uptimeMillis() + MAP_ECHO_HOLD_MS;
            ui.removeCallbacks(expireMapEcho);
            ui.postAtTime(expireMapEcho, recentMapEchoUntil);
        }
        show(echo, Double.isFinite(range) ? String.format(Locale.US, "%.2f m", range) : "—");
        show(echoNote, estimate != null && Double.isFinite(estimate.radialMetresPerSecond)
                ? String.format(Locale.US, "%+.3f m/s radial", estimate.radialMetresPerSecond) : status);
        if (status.equals("Speaker route required") || status.equals("Sonar unavailable") || status.equals("High band unavailable")) {
            sonarFailed = status.equals("Sonar unavailable");
            pinging = false;
            if (surveyMode == SurveySession.Mode.ECHO && survey != null && survey.interrupt(status)) {
                ui.removeCallbacks(checkTimeout);
            }
            if (walk != null) walkSonarStopped = true;
            if (showMap && survey == null) mapScanIssue = status;
            if (quickWall != null && quickWall.collecting()) pauseQuickWall(status);
            updateButtons();
        } else updateScope();
        updateMapEcho();
        if (quickWall != null && quickWall.collecting() && estimate != null && estimate.directHeard) {
            collectQuickWall(estimate, capturedNanos);
        }
        if (surveyMode == SurveySession.Mode.ECHO && survey != null && survey.collecting()) {
            if (survey.offerEcho(range, capturedNanos)) stopAccepted();
            else if (!survey.collecting()) { ui.removeCallbacks(checkTimeout); setSonar(false); }
            else updateSurvey();
        }
        double anchorRange = simpleUi && walk != null && estimate != null && estimate.directHeard
                ? confirmWalkAnchor(estimate, capturedNanos) : Double.NaN;
        if (simpleUi && walk != null && walk.points() == 1) {
            if (pose.moving()) stationaryEchoes.clear();
            else if (estimate != null && estimate.directHeard) {
                stationaryEchoes.offer(range, estimate.mappingRanges, capturedNanos);
                if (walkAligned && Double.isFinite(range)) correction.observe(0, 0, range, capturedNanos, walkWalls);
            }
            updateSimpleMap();
        }
        if (walk != null && Double.isFinite(walkHeading)) {
            long now = System.nanoTime();
            boolean placed;
            if (Double.isFinite(anchorRange)) placed = walk.echo(anchorRange, capturedNanos, now);
            else if (simpleUi && estimate != null && !Double.isFinite(range)) {
                placed = walk.mappingEcho(estimate.mappingRanges, capturedNanos, now);
            } else placed = walk.echo(range, capturedNanos, now);
            if (placed) {
                requestWalkFit(walk);
                updateSurvey();
            }
        }
    }

    private void renderBearing(PassiveDsp.Bearing estimate, String status) {
        if (!listening) return;
        angle = estimate == null ? Double.NaN : estimate.angleDegrees;
        bearingState = estimate == null ? status : "Front/back unresolved";
        updateScope();
    }

    private void receiveSound(String status, List<OfflineClassifier.Detection> labels, double db,
                              boolean clipped, long endNanos) {
        renderLabels(status, labels);
        latestDetections = labels == null ? Collections.emptyList() : labels;
        latestDetectionTime = endNanos;
        String target = qualifiedLabel(latestDetections);
        if (surveyMode == SurveySession.Mode.SOUND && survey != null && survey.collecting()) {
            if (survey.offerSound(target, db, clipped, endNanos)) stopAccepted();
            else updateSurvey();
        }
        if (pinAtOrigin && !clipped && pinLabel.equalsIgnoreCase(target) && Math.abs(db - pinLevel) <= 3) {
            pinUntil = endNanos + 4_000_000_000L;
            ui.removeCallbacks(expirePin);
            ui.postDelayed(expirePin, 4100);
        }
        updateButtons();
    }

    private void renderLabels(String status, List<OfflineClassifier.Detection> labels) {
        if (labels == null) { show(sounds, status); return; }
        if (labels.isEmpty()) { show(sounds, "Unidentified"); return; }
        StringBuilder output = new StringBuilder();
        int base = 0, custom = 0;
        for (OfflineClassifier.Detection item : labels) {
            if (item.custom ? custom++ >= 2 : base++ >= 2) continue;
            if (output.length() > 0) output.append('\n');
            if (!item.custom && item.score < .60f) output.append("Possible ");
            output.append(item.label);
        }
        show(sounds, output);
    }

    private static void show(TextView view, CharSequence value) {
        if (!TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private static String qualifiedLabel(List<OfflineClassifier.Detection> detections) {
        OfflineClassifier.Detection best = null;
        for (OfflineClassifier.Detection item : detections) {
            if ((item.custom || item.score >= .45f) && (best == null || item.score > best.score)) best = item;
        }
        return best == null ? null : best.label;
    }

    private String currentSound() {
        return System.nanoTime() - latestDetectionTime < 4_000_000_000L ? qualifiedLabel(latestDetections) : null;
    }

    private void chooseSound() {
        String label = currentSound();
        if (!listening || survey != null || walk != null) return;
        if (label == null) {
            surveyMessage = "Waiting for a steady sound";
            updateSurvey();
            return;
        }
        if (!effectsOff) {
            surveyMessage = "Mic level processing active";
            updateSurvey();
            return;
        }
        beginSurvey(SurveySession.Mode.SOUND, label);
    }

    private void toggleMap() {
        if (survey != null || walk != null || quickWall != null) return;
        showMap = !showMap;
        placing = null;
        if (!showMap) {
            pendingMapScan = false;
            mapScanIssue = "";
        }
        surveyMessage = "";
        updateButtons();
    }

    private void togglePerspective() {
        perspective = !perspective;
        preferences.edit().putBoolean("mapPerspective", perspective).apply();
        updateSurvey();
    }

    private void toggleRetrace() {
        if (walk != null || survey != null || walkedX == null || walkedX.length < 2) return;
        retracing = !retracing;
        setQuickWallView(false);
        placing = null;
        viewWalk = true;
        surveyMessage = "";
        updateButtons();
    }

    private void openQuickWall() {
        if (!showMap || survey != null || walk != null || quickWall != null || stopping || sonarFailed) return;
        if (quickWallFit != null && !viewQuickWall) {
            new AlertDialog.Builder(this).setTitle("Quick wall")
                    .setItems(new String[]{"New sweep", "Saved wall"}, (dialog, which) -> {
                        if (which == 0) beginQuickWall();
                        else {
                            surveyMessage = "";
                            setQuickWallView(true);
                            updateButtons();
                        }
                    }).setNegativeButton("Cancel", null).show();
            return;
        }
        beginQuickWall();
    }

    private void beginQuickWall() {
        pendingMapScan = false;
        setSonar(false);
        setQuickWallView(false);
        quickWall = new QuickWallCapture();
        quickWallHeading = Double.NaN;
        placing = null;
        retracing = false;
        surveyMessage = "";
        if (!listening && pipeline == null) toggleListening();
        updateButtons();
    }

    private void measureQuickWall() {
        if (quickWall.collecting()) return;
        if (!listening) {
            if (pipeline == null) toggleListening();
            return;
        }
        String issue = poseIssue();
        if (!issue.isEmpty()) { surveyMessage = issue; updateSurvey(); return; }
        if (quickWall.step() == 0) quickWallHeading = pose.heading();
        if (!quickWall.begin(System.nanoTime())) return;
        surveyMessage = "";
        setSonar(true);
        ui.removeCallbacks(quickWallTimeout);
        ui.postDelayed(quickWallTimeout, 9100);
        updateButtons();
    }

    private void collectQuickWall(EchoSonar.Estimate estimate, long stamp) {
        int priorStep = quickWall.step();
        if (!quickWall.offer(estimate.mappingRanges, stamp)) { updateSurvey(); return; }
        ui.removeCallbacks(quickWallTimeout);
        setSonar(false);
        if (quickWall.step() == priorStep) {
            surveyMessage = "No repeatable echo · Retry";
        } else {
            double[][] candidates = quickWall.ranges();
            if (quickWall.complete()) {
                QuickWallSweep.Fit fit = QuickWallSweep.fit(candidates);
                quickWall = null;
                if (fit != null) {
                    quickWallFit = fit;
                    saveQuickWall(candidates);
                    setQuickWallView(true);
                } else {
                    surveyMessage = "Wall direction uncertain";
                }
            }
        }
        updateButtons();
    }

    private void pauseQuickWall(String reason) {
        if (quickWall == null || !quickWall.collecting()) return;
        ui.removeCallbacks(quickWallTimeout);
        quickWall.pause();
        surveyMessage = reason;
        setSonar(false);
        updateButtons();
    }

    private void cancelMapSurvey() {
        if (quickWall == null) { cancelSurvey(""); return; }
        pauseQuickWall("");
        quickWall = null;
        surveyMessage = "";
        updateButtons();
    }

    private void setQuickWallView(boolean visible) {
        if (viewQuickWall == visible) return;
        viewQuickWall = visible;
        preferences.edit().putBoolean("viewQuickWall", visible).apply();
    }

    private void markPressed() {
        if (!showMap || survey != null || !viewWalk || (walk == null && walkedX == null)) return;
        if (placing != null) {
            placing = null;
            updateSurvey();
            return;
        }
        List<FloorLandmark> marks = walk == null ? savedMarks : walkMarks;
        WalkTrace editingTrace = walk;
        FloorLandmark.Kind[] kinds = FloorLandmark.Kind.values();
        List<String> options = new ArrayList<>();
        if (marks.size() < LANDMARK_LIMIT) for (FloorLandmark.Kind kind : kinds) options.add(kind.label);
        int undo = options.size();
        if (!marks.isEmpty()) options.add("Undo last marker");
        new AlertDialog.Builder(this).setTitle("Mark")
                .setItems(options.toArray(new String[0]), (dialog, selected) -> {
                    if (editingTrace != walk || !viewWalk) return;
                    if (selected == undo) {
                        marks.remove(marks.size() - 1);
                        if (marks == savedMarks) saveLandmarks();
                    } else placing = kinds[selected];
                    updateSurvey();
                }).setNegativeButton("Cancel", null).show();
    }

    private void placeLandmark(double x, double y) {
        if (placing == null || !FloorLandmark.valid(x, y)) return;
        List<FloorLandmark> marks = walk == null ? savedMarks : walkMarks;
        if (marks.size() >= LANDMARK_LIMIT) return;
        marks.add(new FloorLandmark(placing, x, y));
        placing = null;
        if (marks == savedMarks) saveLandmarks();
        updateSurvey();
    }

    private void beginSurvey(SurveySession.Mode mode, String label) {
        if (!listening || survey != null || walk != null || quickWall != null || (mode == SurveySession.Mode.ECHO && sonarFailed)) return;
        surveyMode = mode;
        surveySound = label;
        survey = new SurveySession(mode, label);
        setSonar(false);
        pinAtOrigin = false;
        surveyHeading = Double.NaN;
        retracing = false;
        placing = null;
        viewWalk = false;
        setQuickWallView(false);
        showMap = true;
        surveyMessage = "";
        updateButtons();
    }

    private void walkPressed() {
        if (walk != null) { finishWalk("Walk saved"); return; }
        if (survey != null || quickWall != null) return;
        LinearLayout fields = vertical();
        fields.setPadding(dp(24), 0, dp(24), 0);
        EditText length = new EditText(this);
        length.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        length.setHint("Step length (cm)");
        length.setText(String.format(Locale.US, "%.0f", stride * 100));
        fields.addView(length);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Walk map")
                .setMessage("Hold the screen level. Point the top edge along your walk. Use your average step length in centimetres.")
                .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Start", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            double step;
            try { step = Double.parseDouble(length.getText().toString().trim().replace(',', '.')) / 100; }
            catch (NumberFormatException invalid) { length.setError("Enter centimetres"); return; }
            if (!Double.isFinite(step) || step < .20 || step > 1.20) { length.setError("Use 20–120 cm"); return; }
            stride = step;
            preferences.edit().putFloat("stride", (float) step).apply();
            dialog.dismiss();
            if (listening) beginWalk();
            else {
                pendingWalk = true;
                if (pipeline == null) toggleListening();
                updateSurvey();
            }
        });
    }

    private void beginWalk() {
        if (!listening || walk != null || survey != null || quickWall != null) return;
        if (!simpleUi && (!pose.motionAvailable() || !pose.headingSupported())) {
            surveyMessage = "Compass and motion required";
            updateSurvey();
            return;
        }
        walk = new WalkTrace(System.nanoTime());
        stationaryEchoes.clear();
        lastStationaryReadings = new double[0];
        odometry = new StepOdometry(stride);
        walkHeading = pose.heading();
        headingLoss = 0;
        walkWalls = NO_WALLS;
        correction = new EchoCorrection();
        walkAligned = false;
        originEcho.clear();
        walkFrameAngle = Double.NaN;
        walkWallStatus = WallRegistration.Status.UNCERTAIN;
        localWalkWalls = NO_WALLS;
        walkObjects = AcousticObjects.NONE;
        walkMarks.clear();
        placing = null;
        retracing = false;
        walkSonarStopped = sonarFailed;
        viewWalk = showMap = true;
        setQuickWallView(false);
        pinAtOrigin = false;
        surveyMessage = "";
        walkStatus = Double.isFinite(walkHeading) ? "Walk with top edge forward" : "Waiting for compass · Hold level";
        pose.walking(this::recordWalkStep);
        setSonar(false);
        setSonar(!sonarFailed);
        updateButtons();
    }

    private void recordWalkStep(long stamp, double vertical, double heading) {
        if (walk == null) return;
        if (simpleUi) {
            walk.pose(stamp, Double.isFinite(walkHeading) ? Math.IEEEremainder(heading - walkHeading, 360) : Double.NaN,
                    !pose.moving());
        } else walk.pose(stamp, Double.isFinite(heading), !pose.moving());
        if (!Double.isFinite(heading)) {
            odometry.offer(stamp, vertical, Double.NaN);
            if (headingLoss == 0) headingLoss = stamp;
            if (!walkStatus.equals("Heading paused · Hold level")) {
                walkStatus = "Heading paused · Hold level";
                updateSurvey();
            }
            if (walk.points() > 1 && pose.moving() && stamp - headingLoss > 900_000_000L) {
                finishWalk("Heading lost · Walk saved");
            }
            return;
        }
        boolean recovered = headingLoss != 0 || !Double.isFinite(walkHeading);
        if (!Double.isFinite(walkHeading)) walkHeading = heading;
        headingLoss = 0;
        if (recovered) {
            walkStatus = "Walk with top edge forward";
            updateSurvey();
        }
        if (odometry.offer(stamp, vertical, Math.IEEEremainder(heading - walkHeading, 360))) {
            for (int i = 0; i < odometry.committedCount() && !walk.full(); i++) {
                walk.step(odometry.committedX(i), odometry.committedY(i), odometry.committedTime(i));
            }
            if (walk.full()) finishWalk("Map full · Walk saved");
            else updateSurvey();
        }
        if (walk != null) requestWalkFit(walk);
    }

    private void finishWalk(String message) {
        WalkTrace finished = walk;
        if (finished == null) return;
        pose.walking(null);
        finished.settle(System.nanoTime());
        int steps = odometry.steps();
        walk = null;
        odometry = null;
        placing = null;
        if (simpleUi && finished.points() == 1) {
            double[] local = stationaryEchoes.ranges(System.nanoTime());
            if (local.length == 0) local = lastStationaryReadings;
            if (local.length > 0) {
                savedStationary = local;
                saveStationary();
                message = "Stationary scan saved";
            } else if (message.equals("Walk saved")) message = "No confirmed echo";
        } else if (finished.points() > 1) {
            walkedX = finished.x();
            walkedY = finished.y();
            walkedEcho = finished.echoes();
            WalkTrace.Soundings samples = finished.soundings(WALK_SOUNDINGS);
            walkedEchoX = samples.x;
            walkedEchoY = samples.y;
            walkedEchoRanges = samples.ranges;
            walkedWalls = simpleUi ? localWalkWalls : walkWalls;
            savedObjects = walkObjects;
            savedWalkAligned = false;
            savedWalkFromMark = simpleUi && quickWallFit != null;
            registerSavedWalk();
            savedMarks.clear();
            savedMarks.addAll(walkMarks);
            savedWalkTrace = finished;
            saveWalk();
            viewStationary = false;
            preferences.edit().putBoolean("viewStationary", false).apply();
            preferences.edit().putBoolean("viewWalk", true).apply();
            requestWalkFit(finished);
        } else if (message.equals("Walk saved")) message = "No walk captured";
        if (simpleUi) {
            ui.removeCallbacks(expireDirection);
            ui.removeCallbacks(expireStationaryEchoes);
            stationaryEchoes.clear();
        }
        surveyMessage = message;
        setSonar(false);
        updateButtons();
    }

    private double confirmWalkAnchor(EchoSonar.Estimate estimate, long stamp) {
        if (quickWallFit == null || walk.points() != 1 || pose.moving()) {
            originEcho.clear();
            return Double.NaN;
        }
        return originEcho.offer(stamp, quickWallFit.distanceMetres, estimate.rangeMetres, estimate.mappingRanges);
    }

    private void updateSimpleMap() {
        if (!simpleUi || startStopButton == null || isDestroyed()) return;
        boolean active = walk != null, anchor = quickWallFit != null;
        if (pendingWalk || active && walk.points() == 1 || !active && viewStationary) {
            renderStationaryMap(active);
            updateSimpleControl(active);
            return;
        }
        ui.removeCallbacks(expireStationaryEchoes);
        roomMap.stationaryView(false);
        boolean aligned = active ? walkAligned : savedWalkAligned || savedRegistration != null && savedRegistration.aligned;
        boolean savedRoute = !active && walkedX != null;
        boolean anchorVisible = anchor && (aligned || !active && !savedRoute);
        roomMap.separateWall(anchor && !aligned && (active || savedRoute) ? savedWallFootprint() : null);
        double[][] walls = active ? walkWalls : savedRoute ? AcousticObjects.openDoorways(walkedWalls,savedObjects) : NO_WALLS;
        double[] x = savedRoute ? walkedX : new double[]{0}, y = savedRoute ? walkedY : new double[]{0};
        double[] echoX = savedRoute ? walkedEchoX : null, echoY = savedRoute ? walkedEchoY : null;
        double[] echoRanges = savedRoute ? walkedEchoRanges : null;
        double[] fallbackEchoes = savedRoute ? walkedEcho : null;
        List<FloorLandmark> marks = savedRoute ? savedMarks : Collections.emptyList();
        if (savedRoute && !savedWalkAligned && aligned && savedRegistration.angleRadians != 0) {
            double angle = savedRegistration.angleRadians;
            double[][] path = rotatePositions(x, y, angle);
            x = path[0];
            y = path[1];
            double[][] echoes = rotatePositions(echoX, echoY, angle);
            echoX = echoes[0];
            echoY = echoes[1];
            double[][] rotatedWalls = new double[walls.length][];
            for (int i = 0; i < walls.length; i++) {
                double[] wall = walls[i];
                double[][] endpoints = rotatePositions(new double[]{wall[0], wall[2]}, new double[]{wall[1], wall[3]}, angle);
                rotatedWalls[i] = new double[]{endpoints[0][0], endpoints[1][0], endpoints[0][1], endpoints[1][1]};
            }
            walls = rotatedWalls;
            List<FloorLandmark> rotatedMarks = new ArrayList<>();
            for (FloorLandmark mark : marks) {
                double mx = Math.cos(angle) * mark.x - Math.sin(angle) * mark.y;
                double my = Math.sin(angle) * mark.x + Math.cos(angle) * mark.y;
                if (FloorLandmark.valid(mx, my)) rotatedMarks.add(new FloorLandmark(mark.kind, mx, my));
            }
            marks = rotatedMarks;
        }
        double[][] reflectionWalls = walls;
        if (anchorVisible && !active) {
            walls = LiveWallMap.join(walls, new double[][]{savedWallFootprint()});
            if (aligned) reflectionWalls = walls;
        }
        if (active) {
            WalkTrace.Soundings samples = walk.soundings(WALK_SOUNDINGS);
            x = walk.x();
            y = walk.y();
            echoX = samples.x;
            echoY = samples.y;
            echoRanges = samples.ranges;
            updateCorrection(x[x.length - 1], y[y.length - 1]);
        } else if (anchorVisible && !savedRoute) {
            echoX = QuickWallSweep.X;
            echoY = QuickWallSweep.Y;
            echoRanges = quickWallFit.measuredRanges;
        }
        roomMap.perspective(true);
        roomMap.uncertainRoute(anchor && !aligned && (active || savedRoute));
        double objectAngle = savedRoute && !savedWalkAligned && aligned ? savedRegistration.angleRadians : 0;
        roomMap.objects(active ? walkObjects : savedRoute ? savedObjects : AcousticObjects.NONE, objectAngle);
        roomMap.updateWalk(x, y, fallbackEchoes, echoX, echoY, echoRanges, walls,
                active || savedRoute ? x.length - 1 : -1, false);
        roomMap.landmarks(marks, null, null);
        if (!active) roomMap.correction(null);
        showDirection(active, anchorVisible, reflectionWalls);
        String status = active ? simpleWalkStatus(anchor, aligned) : pendingWalk ? "Opening mic"
                : savedRoute && anchor && !aligned ? savedAlignmentStatus()
                : !surveyMessage.isEmpty() ? surveyMessage : anchor ? "Start at saved wall mark"
                : savedRoute ? "Saved map" : "Ready";
        roomMap.sonarHud("Sonar map", status);
        updateSimpleControl(active);
    }

    private void updateSimpleControl(boolean active) {
        show(startStopButton, active || pendingWalk || pipeline != null && !stopping ? "Stop" : "Start");
        startStopButton.setEnabled(!stopping);
    }

    private void renderStationaryMap(boolean active) {
        roomMap.objects(AcousticObjects.NONE, 0);
        boolean live = active || pendingWalk;
        roomMap.separateWall(active && quickWallFit != null && !walkAligned ? savedWallFootprint() : null);
        double[] ranges = live ? stationaryEchoes.ranges(System.nanoTime()) : savedStationary;
        ui.removeCallbacks(expireDirection);
        ui.removeCallbacks(expireStationaryEchoes);
        if (active && ranges.length > 0) {
            lastStationaryReadings = ranges;
            ui.postDelayed(expireStationaryEchoes, 500);
        }
        roomMap.perspective(true);
        roomMap.stationaryView(true);
        roomMap.uncertainRoute(false);
        if (active && !pose.moving()) updateCorrection(0, 0);
        else {
            if (active) correction.aim(0, 0, NO_WALLS, System.nanoTime());
            roomMap.correction(null);
        }
        roomMap.updateWalk(new double[]{0}, new double[]{0}, null, new double[ranges.length], new double[ranges.length],
                ranges, active && walkAligned ? walkWalls : NO_WALLS, -1, false);
        roomMap.landmarks(Collections.emptyList(), null, null);
        double[] reflection = null;
        if (active && walkAligned && quickWallFit != null) {
            double[][] reference = {savedWallFootprint()};
            for (double candidate : ranges) {
                reflection = LiveWallMap.reflection(0, 0, candidate, reference);
                if (reflection != null) break;
            }
        }
        if (reflection != null) roomMap.wallEcho(0, 0, reflection[0], reflection[1]);
        else roomMap.wallEcho(Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        String status;
        if (pendingWalk) status = "Opening mic";
        else if (!active) status = "Saved scan";
        else if (walkSonarStopped) status = mapScanIssue.isEmpty() ? "Sonar paused" : mapScanIssue;
        else if (ranges.length == 0) status = "Listening for echoes";
        else status = "Live ranges";
        roomMap.sonarHud("Sonar map", status);
    }

    private void saveStationary() {
        JSONArray ranges = new JSONArray();
        try {
            for (double range : savedStationary) ranges.put(range);
            viewStationary = true;
            preferences.edit().putString("stationaryEchoes", ranges.toString()).putBoolean("viewStationary", true).apply();
        } catch (JSONException invalid) { }
    }

    private void restoreStationary() {
        if (!preferences.getBoolean("viewStationary", false)) return;
        try {
            JSONArray encoded = new JSONArray(preferences.getString("stationaryEchoes", "[]"));
            if (encoded.length() == 0 || encoded.length() > 4) return;
            double[] ranges = new double[encoded.length()];
            for (int i = 0; i < ranges.length; i++) {
                ranges[i] = encoded.getDouble(i);
                if (!(ranges[i] >= .45 && ranges[i] <= 5)) return;
            }
            savedStationary = ranges;
            viewStationary = true;
        } catch (JSONException invalid) { }
    }

    private void registerSavedWalk() {
        savedRegistration = quickWallFit == null || !savedWalkFromMark ? null
                : WallRegistration.fit(walkedX, walkedY, walkedEchoX, walkedEchoY, walkedEchoRanges, savedWallFootprint());
    }

    private double[] savedWallFootprint() {
        return new double[]{quickWallFit.x1, quickWallFit.y1, quickWallFit.x2, quickWallFit.y2};
    }

    private static double[][] rotatePositions(double[] x, double[] y, double angle) {
        if (x == null || y == null) return new double[][]{x, y};
        double[] rx = new double[x.length], ry = new double[y.length];
        double cosine = Math.cos(angle), sine = Math.sin(angle);
        for (int i = 0; i < x.length; i++) {
            rx[i] = cosine * x[i] - sine * y[i];
            ry[i] = sine * x[i] + cosine * y[i];
        }
        return new double[][]{rx, ry};
    }

    private String savedAlignmentStatus() {
        if (savedRegistration == null) return "Alignment unknown";
        if (savedRegistration.status == WallRegistration.Status.OUT_OF_REACH) return "Echoes cannot reach saved wall";
        return savedRegistration.conflict ? "Wall alignment conflicts" : "Alignment unknown";
    }

    private String simpleWalkStatus(boolean anchor, boolean aligned) {
        if (walkSonarStopped) return "Sonar paused · Path only";
        if (!Double.isFinite(walkHeading) || headingLoss != 0) return "Hold phone flat";
        if (anchor && walkWallStatus == WallRegistration.Status.OUT_OF_REACH) return "Echoes cannot reach saved wall";
        if (anchor && !aligned) return "Scanning · Alignment unconfirmed";
        return walk.points() == 1 ? "Walk slowly · Top edge forward" : "Scanning";
    }

    private void showDirection(boolean active, boolean anchorVisible, double[][] walls) {
        ui.removeCallbacks(expireDirection);
        if (active) {
            WalkTrace.Sounding echo = walk.latest();
            long age = echo == null ? DIRECTION_AGE_NS : System.nanoTime() - echo.time;
            if (age >= 0 && age < DIRECTION_AGE_NS) {
                double[] hit = LiveWallMap.reflection(echo.x, echo.y, echo.range, walls);
                if (hit != null) {
                    roomMap.wallEcho(echo.x, echo.y, hit[0], hit[1]);
                    ui.postDelayed(expireDirection, Math.max(1, (DIRECTION_AGE_NS - age) / 1_000_000L + 1));
                    return;
                }
            }
        } else if (anchorVisible) {
            roomMap.wallEcho(0, 0, quickWallFit.distanceMetres * quickWallFit.normalX,
                    quickWallFit.distanceMetres * quickWallFit.normalY, true);
            return;
        }
        roomMap.wallEcho(Double.NaN, Double.NaN, Double.NaN, Double.NaN);
    }

    private void updateCorrection(double x, double y) {
        long now = System.nanoTime();
        WalkTrace.Sounding echo = walk.latest();
        if (echo != null && !walkSonarStopped) correction.observe(echo.x, echo.y, echo.range, echo.time, walkWalls);
        correction.aim(x, y, walkSonarStopped ? NO_WALLS : walkWalls, now);
        roomMap.correction(correction.view(now));
    }

    private void requestWalkFit(WalkTrace trace) {
        int revision = trace.soundingRevision();
        boolean checkAnchor = trace == walk && simpleUi && quickWallFit != null;
        boolean freshEchoes = trace != lastFit || revision != lastFitRevision;
        if (revision == 0 || !freshEchoes && lastFitPoints == trace.points()) return;
        pendingFit = trace;
        if (fittingWalk || isDestroyed()) return;
        pendingFit = null;
        lastFit = trace;
        lastFitRevision = revision;
        lastFitPoints = trace.points();
        WalkTrace.Soundings samples = trace.soundings(WALK_SOUNDINGS);
        if (samples.ranges.length < (checkAnchor ? 2 : 5)) return;
        double[] anchor = checkAnchor ? savedWallFootprint() : null;
        double[] pathX = trace.x(), pathY = trace.y();
        double[][] prior = (trace == walk ? (simpleUi ? localWalkWalls : walkWalls) : walkedWalls).clone();
        fittingWalk = true;
        wallFitter.execute(() -> {
            double[][] segments = freshEchoes ? EchoSurvey.fitWalkingWalls(samples.x, samples.y, samples.ranges) : NO_WALLS;
            AcousticObjects.Candidate[] objects = AcousticObjects.detect(LiveWallMap.join(prior, segments),
                    samples.x, samples.y, samples.ranges, pathX, pathY);
            WallRegistration.Result registration = anchor == null ? null
                    : WallRegistration.fit(pathX, pathY, samples.x, samples.y, samples.ranges, anchor);
            ui.post(() -> {
                fittingWalk = false;
                if (isDestroyed()) return;
                if (trace == walk) {
                    if (simpleUi) applyWalkFit(segments, anchor, registration, objects);
                    else if (freshEchoes) walkWalls = segments;
                    walkObjects = objects;
                }
                if (trace == savedWalkTrace) {
                    savedObjects = objects;
                    if (freshEchoes) walkedWalls = simpleUi ? LiveWallMap.join(walkedWalls, segments) : segments;
                    saveWalk();
                }
                updateSurvey();
                if (pendingFit != null) requestWalkFit(pendingFit);
            });
        });
    }

    private void restoreObjects() {
        if (walkedEchoRanges == null || walkedX == null) return;
        double[] x = walkedEchoX, y = walkedEchoY, r = walkedEchoRanges, px = walkedX, py = walkedY;
        double[][] walls = walkedWalls;
        wallFitter.execute(() -> {
            double[][] fitted = EchoSurvey.fitWalkingWalls(x,y,r);
            double[][] merged = LiveWallMap.join(walls,fitted);
            AcousticObjects.Candidate[] objects = AcousticObjects.detect(merged,x,y,r,px,py);
            ui.post(() -> {
                if (isDestroyed() || walkedX != px) return;
                walkedWalls = merged;
                savedObjects = objects;
                updateSimpleMap();
            });
        });
    }

    private void applyWalkFit(double[][] segments, double[] anchor, WallRegistration.Result registration,
                              AcousticObjects.Candidate[] objects) {
        localWalkWalls = LiveWallMap.join(localWalkWalls, segments);
        double angle = registration != null && registration.aligned ? registration.angleRadians : Double.NaN;
        if (!Double.isFinite(angle)) {
            walkWalls = localWalkWalls;
        } else if (angle == walkFrameAngle && walkObjects.length == 0 && objects.length == 0) {
            walkWalls = LiveWallMap.join(walkWalls, segments);
        } else {
            // Yeapps code: Registration rotates the path into calibration space. Display its inverse on the live path.
            double[][] p = rotatePositions(new double[]{anchor[0], anchor[2]}, new double[]{anchor[1], anchor[3]}, -angle);
            walkWalls = LiveWallMap.join(localWalkWalls, new double[][]{{p[0][0], p[1][0], p[0][1], p[1][1]}});
        }
        walkWalls = AcousticObjects.openDoorways(walkWalls,objects);
        if (Double.compare(angle, walkFrameAngle) != 0) correction = new EchoCorrection();
        walkFrameAngle = angle;
        walkAligned = Double.isFinite(angle);
        walkWallStatus = registration == null ? WallRegistration.Status.UNCERTAIN : registration.status;
    }

    private void measurePressed() {
        if (walk != null) return;
        if (quickWall != null) { measureQuickWall(); return; }
        if (survey == null) {
            if (listening) beginSurvey(SurveySession.Mode.ECHO, null);
            else if (pipeline == null) {
                pendingMap = true;
                toggleListening();
            }
            return;
        }
        if (survey.collecting() || solving) return;
        if (!listening) {
            if (pipeline == null) toggleListening();
            return;
        }
        String issue = poseIssue();
        if (!issue.isEmpty()) {
            surveyMessage = issue;
            updateSurvey();
            return;
        }
        if (survey.step() == 0) surveyHeading = pose.heading();
        if (!survey.begin(System.nanoTime())) return;
        surveyMessage = "";
        if (surveyMode == SurveySession.Mode.ECHO) setSonar(true);
        ui.removeCallbacks(checkTimeout);
        ui.postDelayed(checkTimeout, 16_100);
        updateButtons();
    }

    private String poseIssue() {
        if (pose.moving()) return "Hold still";
        if (pose.flatKnown() && !pose.flat()) return "Lay phone flat";
        if (quickWall != null && quickWall.step() > 0 && Math.abs(Math.IEEEremainder(pose.heading() - quickWallHeading, 360)) > 14) {
            return "Match start angle";
        }
        if (survey != null && survey.step() > 0 && Math.abs(Math.IEEEremainder(pose.heading() - surveyHeading, 360)) > 14) {
            return "Match start angle";
        }
        return "";
    }

    private void poseChanged() {
        if (pinAtOrigin && pose.moving()) pinAtOrigin = false;
        if (quickWall != null && quickWall.collecting()) {
            String issue = poseIssue();
            if (!issue.isEmpty()) pauseQuickWall(issue + " · Retry");
        }
        if (survey != null && survey.collecting()) {
            String issue = poseIssue();
            if (!issue.isEmpty() && survey.interrupt(issue)) {
                ui.removeCallbacks(checkTimeout);
                if (surveyMode == SurveySession.Mode.ECHO) setSonar(false);
                updateButtons();
            }
        }
        updateScope();
    }

    private void surveyTimeout() {
        if (survey == null || !survey.timeout(System.nanoTime())) return;
        if (surveyMode == SurveySession.Mode.ECHO) setSonar(false);
        updateButtons();
    }

    private void stopAccepted() {
        ui.removeCallbacks(checkTimeout);
        double[] readings = survey.readings();
        if (surveyMode == SurveySession.Mode.ECHO) setSonar(false);
        if (!survey.complete()) { updateButtons(); return; }
        SurveySession finished = survey;
        if (surveyMode == SurveySession.Mode.ECHO) {
            if (Math.abs(readings[0] - readings[readings.length - 1]) > .12 && survey.retryLast("Return to the start mark")) {
                updateButtons();
                return;
            }
            savedEcho = readings;
            savedWall = wallOf(readings);
            saveMap(readings);
            cancelSurvey(savedWall == null ? "Echo stations saved" : "Wall estimate saved");
            return;
        }
        solving = true;
        updateSurvey();
        new Thread(() -> {
            SourceScan.Estimate result = SourceScan.solve(readings);
            runOnUiThread(() -> {
                if (isDestroyed() || survey != finished || !solving) return;
                if (!result.valid && result.reason.equals("Sound changed") && survey.retryLast("Match the start mark and sound")) {
                    solving = false;
                    updateButtons();
                    return;
                }
                showMap = false;
                if (result.valid && result.hasRange && poseIssue().isEmpty()) {
                    pin = result;
                    pinLabel = surveySound;
                    pinHeading = surveyHeading;
                    pinLevel = readings[readings.length - 1];
                    pinAtOrigin = true;
                    pinUntil = System.nanoTime() + 4_000_000_000L;
                    ui.removeCallbacks(expirePin);
                    ui.postDelayed(expirePin, 4100);
                    cancelSurvey("Approximate sound pin");
                } else {
                    cancelSurvey(result.valid ? "Position uncertain" : result.reason);
                }
            });
        }, "WhaleSense position fit").start();
    }

    private void cancelSurvey(String message) {
        ui.removeCallbacks(checkTimeout);
        pendingMap = false;
        if (surveyMode == SurveySession.Mode.ECHO) setSonar(false);
        survey = null;
        surveyMode = null;
        surveySound = null;
        solving = false;
        surveyMessage = message;
        updateButtons();
    }

    private void pauseSurvey(String message) {
        pendingMap = false;
        if (survey == null) return;
        ui.removeCallbacks(checkTimeout);
        if (solving && survey.complete()) survey.retryLast(message);
        else survey.interrupt(message);
        solving = false;
        surveyMessage = message;
        if (surveyMode == SurveySession.Mode.ECHO) setSonar(false);
    }

    private void updateSurvey() {
        if (roomMap == null) return;
        if (simpleUi) { updateSimpleMap(); return; }
        boolean guiding = survey != null || quickWall != null;
        boolean quickResult = !guiding && viewQuickWall && quickWallFit != null;
        boolean floorPlan = showMap && !guiding && !quickResult && viewWalk && (walk != null || walkedX != null);
        boolean threeDimensional = showMap && !guiding && perspective && placing == null;
        int displayHeight = dp(floorPlan || threeDimensional ? 318 : 250);
        if (display.getLayoutParams().height != displayHeight) {
            display.getLayoutParams().height = displayHeight;
            display.requestLayout();
        }
        roomMap.setVisibility(showMap ? View.VISIBLE : View.GONE);
        scope.setVisibility(showMap ? View.GONE : View.VISIBLE);
        show(mapButton, showMap ? "Radar" : "Room map");
        perspectiveButton.setVisibility(showMap && !guiding ? View.VISIBLE : View.GONE);
        perspectiveButton.setEnabled(placing == null);
        show(perspectiveButton, threeDimensional ? "Plan" : "3D");
        mapButton.setEnabled(!guiding && walk == null);
        locateButton.setEnabled(listening && !guiding && walk == null);
        locateButton.setAlpha(locateButton.isEnabled() ? 1 : .55f);
        surveyPanel.setVisibility(guiding || showMap || !surveyMessage.isEmpty() ? View.VISIBLE : View.GONE);
        measureButton.setVisibility(walk == null && (guiding || showMap) ? View.VISIBLE : View.GONE);
        cancelButton.setVisibility(guiding ? View.VISIBLE : View.GONE);
        walkButton.setVisibility(showMap && !guiding ? View.VISIBLE : View.GONE);
        walkButton.setEnabled(!pendingWalk && !pendingMapScan);
        show(walkButton, walk != null ? "Stop walk" : pendingWalk ? "Opening mic" : "Walk map");
        quickWallButton.setVisibility(showMap && !guiding && walk == null ? View.VISIBLE : View.GONE);
        quickWallButton.setEnabled(!stopping && !pendingMap && !pendingWalk && !pendingMapScan && !sonarFailed);
        retraceButton.setVisibility(showMap && !guiding && walk == null && walkedX != null && walkedX.length > 1
                ? View.VISIBLE : View.GONE);
        show(retraceButton, retracing ? "Saved path" : "Retrace");
        markButton.setVisibility(floorPlan ? View.VISIBLE : View.GONE);
        boolean scanControls = showMap && !guiding && walk == null;
        mapScanButton.setVisibility(scanControls ? View.VISIBLE : View.GONE);
        mapScanButton.setEnabled(!pendingMapScan && !pendingMap && !pendingWalk && !sonarFailed && !stopping);
        show(mapScanButton, pendingMapScan ? "Opening" : pinging ? "Stop scan" : "Scan");
        landmarkActions.setVisibility(floorPlan || scanControls || retraceButton.getVisibility() == View.VISIBLE
                ? View.VISIBLE : View.GONE);
        show(markButton, placing == null ? "Mark" : "Cancel");
        boolean collecting = quickWall != null ? quickWall.collecting() : survey != null && survey.collecting();
        measureButton.setEnabled(!solving && !collecting && (guiding || !sonarFailed)
                && !pendingMap && !pendingWalk && !pendingMapScan);
        show(measureButton, solving ? "Fitting" : collecting ? "Measuring" : guiding
                ? listening ? "Measure" : "Resume mic" : pendingMap ? "Opening mic" : "Map wall");
        String note;
        if (walk != null) {
            note = String.format(Locale.US, "%d steps · ~%.1f m walked\n%s", odometry.steps(), odometry.steps() * stride, walkStatus);
            if (walkSonarStopped) note += "\nPath only · Sonar off";
        } else if (quickWall != null) {
            note = quickWallInstruction();
        } else if (guiding) {
            String prefix = surveyMode == SurveySession.Mode.SOUND ? surveySound : "Wall";
            String step = String.format(Locale.US, "%s · %d/%d", prefix,
                    Math.min(survey.step() + 1, SourceScan.POINTS), SourceScan.POINTS);
            String instruction = !surveyMessage.isEmpty() ? surveyMessage : solving ? "Fitting position"
                    : survey.status();
            if (instruction.equals("Measure")) {
                instruction = survey.step() == 0 ? surveyMode == SurveySession.Mode.ECHO
                        ? "Start ~1.2 m from wall · Top edge is forward" : "Start mark · Top edge is forward"
                        : SurveySession.instruction(survey.step());
            }
            note = step + "\n" + instruction;
            if (collecting && !survey.diagnostics().isEmpty()) note += "\n" + survey.diagnostics();
        } else if (quickResult) {
            double offBottom = 180 - Math.abs(quickWallFit.bearingDegrees);
            String direction = offBottom < 1 ? "Bottom edge" : String.format(Locale.US, "~%.0f° %s of bottom edge",
                    offBottom, quickWallFit.normalX >= 0 ? "right" : "left");
            note = String.format(Locale.US, "Wall %.2f m from start · %s", quickWallFit.distanceMetres, direction);
        } else note = retracing && showMap ? "Saved route · Approximate" : !surveyMessage.isEmpty() ? surveyMessage : showMap
                ? viewWalk && walkedX != null ? "Saved walk" : savedEcho == null ? "Walk or measure a wall"
                : savedWall == null ? "Saved echo stations" : "Saved wall estimate" : "";
        show(surveyNote, placing == null ? note : "Tap " + placing.label.toLowerCase(Locale.US) + " location");
        updateMapEcho();
        if (!showMap) return;
        roomMap.perspective(threeDimensional);
        if (!quickResult) roomMap.wallEcho(Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        if (quickResult || quickWall != null) {
            QuickWallSweep.Fit fit = quickResult ? quickWallFit : null;
            roomMap.walkMode(false);
            roomMap.update(QuickWallSweep.X, QuickWallSweep.Y, fit == null ? null : fit.measuredRanges,
                    quickResult ? QuickWallSweep.STOPS : quickWall.step(),
                    fit == null ? null : new double[]{fit.x1, fit.y1, fit.x2, fit.y2},
                    Double.NaN, Double.NaN, null, Double.NaN);
            if (fit != null) roomMap.wallEcho(0, 0, fit.distanceMetres * fit.normalX, fit.distanceMetres * fit.normalY);
            return;
        }
        if (floorPlan) {
            if (walk == null) {
                roomMap.updateWalk(walkedX, walkedY, walkedEcho, walkedEchoX, walkedEchoY, walkedEchoRanges,
                        walkedWalls, walkedEchoRanges == null ? -1 : walkedX.length - 1, retracing);
            } else {
                WalkTrace.Soundings samples = walk.soundings(WALK_SOUNDINGS);
                roomMap.updateWalk(walk.x(), walk.y(), walk.echoes(), samples.x, samples.y, samples.ranges,
                        walkWalls, walk.points() - 1, false);
            }
            roomMap.landmarks(walk == null ? savedMarks : walkMarks, placing, this::placeLandmark);
            return;
        }
        roomMap.walkMode(false);
        double[] samples = guiding ? surveyMode == SurveySession.Mode.ECHO ? survey.readings() : null : savedEcho;
        int captured = guiding ? survey.step() : samples == null ? 0 : samples.length;
        roomMap.update(guiding || samples != null ? SourceScan.X : null, guiding || samples != null ? SourceScan.Y : null,
                samples, captured, guiding ? null : savedWall, Double.NaN, Double.NaN, null, Double.NaN);
    }

    private void updateMapEcho() {
        boolean visible = showMap && survey == null && quickWall == null && (pendingMapScan || pinging || !mapScanIssue.isEmpty());
        mapEchoNote.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (!visible) return;
        if (pendingMapScan) show(mapEchoNote, "Opening mic");
        else if (!mapScanIssue.isEmpty()) show(mapEchoNote, mapScanIssue);
        else if (SystemClock.uptimeMillis() < recentMapEchoUntil) {
            show(mapEchoNote, mapEchoDistance(Double.isFinite(range) ? "Echo" : "Last echo", recentMapEcho));
        } else show(mapEchoNote, Double.isFinite(range) ? "Waiting for echo" : echoNote.getText());
    }

    private String quickWallInstruction() {
        String move;
        switch (quickWall.step()) {
            case 0: move = "Flat, bottom edge toward wall · Start ~1.2 m away"; break;
            case 1: move = "Slide 40 cm toward the right edge · Same angle"; break;
            default: move = "Slide 40 cm toward the bottom edge · Same angle";
        }
        String status = quickWall.collecting() ? "Hold still · " + quickWall.captured() + " pulses" : surveyMessage;
        return "Wall " + (quickWall.step() + 1) + "/3\n" + move + (status.isEmpty() ? "" : "\n" + status);
    }

    private static String mapEchoDistance(String label, double metres) {
        return String.format(Locale.US, "%s %.2f m · Bearing unknown", label, metres);
    }

    private void clearRecentMapEcho() {
        recentMapEcho = Double.NaN;
        recentMapEchoUntil = 0;
        ui.removeCallbacks(expireMapEcho);
    }

    private static double[] wallOf(double[] readings) {
        EchoSurvey.Fit wall = EchoSurvey.fit(SourceScan.X, SourceScan.Y, readings);
        return wall == null ? null : new double[]{wall.x1, wall.y1, wall.x2, wall.y2};
    }

    private void saveQuickWall(double[][] readings) {
        JSONArray rows = new JSONArray();
        try {
            for (double[] station : readings) {
                JSONArray row = new JSONArray();
                for (double value : station) row.put(value);
                rows.put(row);
            }
            preferences.edit().putString("quickWall", rows.toString()).apply();
        } catch (JSONException invalid) { }
    }

    private void restoreQuickWall() {
        try {
            JSONArray rows = new JSONArray(preferences.getString("quickWall", "[]"));
            if (rows.length() != QuickWallSweep.STOPS) return;
            double[][] readings = new double[QuickWallSweep.STOPS][];
            for (int row = 0; row < readings.length; row++) {
                JSONArray stored = rows.getJSONArray(row);
                if (stored.length() < 1 || stored.length() > 8) return;
                readings[row] = new double[stored.length()];
                for (int i = 0; i < readings[row].length; i++) readings[row][i] = stored.getDouble(i);
            }
            quickWallFit = QuickWallSweep.fit(readings);
            viewQuickWall = quickWallFit != null && preferences.getBoolean("viewQuickWall", false);
        } catch (JSONException invalid) { }
    }

    private void saveMap(double[] readings) {
        JSONArray values = new JSONArray();
        try {
            for (double reading : readings) values.put(reading);
            preferences.edit().putString("roomEchoes", values.toString()).putBoolean("viewWalk", false).apply();
        } catch (JSONException invalid) { }
    }

    private void restoreMap() {
        String stored = preferences.getString("roomEchoes", null);
        if (stored == null) return;
        try {
            JSONArray encoded = new JSONArray(stored);
            if (encoded.length() != SourceScan.POINTS) return;
            double[] values = new double[encoded.length()];
            for (int i = 0; i < values.length; i++) {
                values[i] = encoded.getDouble(i);
                if (!Double.isFinite(values[i]) || values[i] < .45 || values[i] > 5) return;
            }
            savedEcho = values;
            savedWall = wallOf(values);
        } catch (JSONException invalid) { }
    }

    private void saveWalk() {
        JSONArray points = new JSONArray(), segments = new JSONArray(), measured = new JSONArray();
        try {
            for (int i = 0; i < walkedX.length; i++) points.put(new JSONArray().put(walkedX[i]).put(walkedY[i])
                    .put(Double.isFinite(walkedEcho[i]) ? walkedEcho[i] : org.json.JSONObject.NULL));
            for (double[] wall : walkedWalls) {
                JSONArray segment = new JSONArray();
                for (double value : wall) segment.put(value);
                segments.put(segment);
            }
            for (int i = 0; i < walkedEchoRanges.length; i++) {
                measured.put(new JSONArray().put(walkedEchoX[i]).put(walkedEchoY[i]).put(walkedEchoRanges[i]));
            }
            preferences.edit().putString("walkPoints", points.toString()).putString("walkWall", segments.toString())
                    .putString("walkSoundings", measured.toString()).putString("walkLandmarks", encodeLandmarks())
                    .putBoolean("walkAligned", savedWalkAligned).putBoolean("walkFromMark", savedWalkFromMark).apply();
        } catch (JSONException invalid) { }
    }

    private void restoreWalk() {
        String stored = preferences.getString("walkPoints", null);
        if (stored == null) return;
        try {
            JSONArray points = new JSONArray(stored);
            if (points.length() < 1 || points.length() > WalkTrace.LIMIT) return;
            double[] x = new double[points.length()], y = new double[points.length()], echoes = new double[points.length()];
            for (int i = 0; i < x.length; i++) {
                JSONArray point = points.getJSONArray(i);
                x[i] = point.getDouble(0);
                y[i] = point.getDouble(1);
                echoes[i] = point.isNull(2) ? Double.NaN : point.getDouble(2);
                if (!Double.isFinite(x[i]) || !Double.isFinite(y[i]) || Math.hypot(x[i], y[i]) > 160
                        || Double.isFinite(echoes[i]) && (echoes[i] < .45 || echoes[i] > 5)) return;
            }
            walkedX = x;
            walkedY = y;
            walkedEcho = echoes;
            viewWalk = preferences.getBoolean("viewWalk", true);
        } catch (JSONException invalid) { }
        restoreWalkSoundings();
        restoreWalkWalls();
        if (walkedX != null) restoreLandmarks();
    }

    private void saveLandmarks() {
        try {
            preferences.edit().putString("walkLandmarks", encodeLandmarks()).apply();
        } catch (JSONException invalid) { }
    }

    private String encodeLandmarks() throws JSONException {
        JSONArray rows = new JSONArray();
        for (FloorLandmark mark : savedMarks) {
            rows.put(new JSONArray().put(mark.kind.name()).put(mark.x).put(mark.y));
        }
        return rows.toString();
    }

    private void restoreLandmarks() {
        try {
            JSONArray rows = new JSONArray(preferences.getString("walkLandmarks", "[]"));
            for (int i = 0; i < rows.length() && i < LANDMARK_LIMIT; i++) {
                JSONArray row = rows.optJSONArray(i);
                if (row == null) continue;
                double x = row.optDouble(1), y = row.optDouble(2);
                if (!FloorLandmark.valid(x, y)) continue;
                try {
                    FloorLandmark.Kind kind = FloorLandmark.Kind.valueOf(row.optString(0));
                    savedMarks.add(new FloorLandmark(kind, x, y));
                } catch (IllegalArgumentException unknownKind) { }
            }
        } catch (JSONException invalid) { }
    }

    private void restoreWalkSoundings() {
        String stored = preferences.getString("walkSoundings", null);
        if (stored == null) return;
        try {
            JSONArray rows = new JSONArray(stored);
            if (rows.length() > WALK_SOUNDINGS) return;
            double[] x = new double[rows.length()], y = new double[x.length], ranges = new double[x.length];
            for (int i = 0; i < x.length; i++) {
                JSONArray row = rows.getJSONArray(i);
                x[i] = row.getDouble(0);
                y[i] = row.getDouble(1);
                ranges[i] = row.getDouble(2);
                if (Math.hypot(x[i], y[i]) > 160 || !Double.isFinite(Math.hypot(x[i], y[i]))
                        || !(ranges[i] >= .45 && ranges[i] <= 5)) return;
            }
            walkedEchoX = x;
            walkedEchoY = y;
            walkedEchoRanges = ranges;
        } catch (JSONException invalid) { }
    }

    private void restoreWalkWalls() {
        try {
            JSONArray rows = new JSONArray(preferences.getString("walkWall", "[]"));
            if (rows.length() == 4 && rows.optJSONArray(0) == null) rows = new JSONArray().put(rows);
            if (rows.length() > WALK_SOUNDINGS) return;
            double[][] walls = new double[rows.length()][4];
            for (int i = 0; i < walls.length; i++) {
                JSONArray row = rows.getJSONArray(i);
                for (int j = 0; j < 4; j++) {
                    double value = row.getDouble(j);
                    if (!Double.isFinite(value) || Math.abs(value) > 165) return;
                    walls[i][j] = value;
                }
            }
            walkedWalls = walls;
        } catch (JSONException invalid) { }
    }

    private void toggleNight() {
        night = !night;
        preferences.edit().putBoolean("night", night).apply();
        applyNight();
    }

    private void applyNight() {
        WindowManager.LayoutParams window = getWindow().getAttributes();
        window.screenBrightness = night ? .12f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
        getWindow().setAttributes(window);
        nightButton.setText(night ? "Night on" : "Night");
    }

    private void configurePair() {
        LinearLayout fields = vertical();
        fields.setPadding(dp(24), 0, dp(24), 0);
        EditText distance = new EditText(this);
        distance.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        distance.setHint("Mic spacing (cm)");
        if (spacing > 0) distance.setText(String.format(Locale.US, "%.1f", spacing * 100));
        fields.addView(distance);
        CheckBox swap = new CheckBox(this);
        swap.setText("Swap left / right");
        swap.setChecked(pairSwapped);
        fields.addView(swap);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Mic pair")
                .setMessage("Enter the measured separation of two independent microphones. Leave blank to disable direction.")
                .setView(fields).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String entry = distance.getText().toString().trim().replace(',', '.');
            double value;
            try { value = entry.isEmpty() ? 0 : Double.parseDouble(entry) / 100; }
            catch (NumberFormatException invalid) { distance.setError("Enter centimetres"); return; }
            if (!Double.isFinite(value) || value != 0 && (value < .012 || value > .25)) {
                distance.setError("Use 1.2–25 cm");
                return;
            }
            spacing = value;
            pairSwapped = swap.isChecked();
            preferences.edit().putFloat("spacing", (float) spacing).putBoolean("swap", pairSwapped).apply();
            if (pipeline != null) pipeline.pair(spacing, pairSwapped);
            angle = Double.NaN;
            updateScope();
            dialog.dismiss();
        });
    }

    @Override public void onRequestPermissionsResult(int request, String[] grants, int[] results) {
        super.onRequestPermissionsResult(request, grants, results);
        if (request != MIC_PERMISSION) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startCapture();
        else {
            if (pendingMapScan) mapScanIssue = "Mic permission needed";
            pendingMap = pendingWalk = pendingMapScan = false;
            input.setText("Mic permission needed");
            if (simpleUi) surveyMessage = "Mic permission needed";
            if (quickWall != null) surveyMessage = "Mic permission needed";
            updateSurvey();
        }
    }

    @Override protected void onStart() { super.onStart(); pose.start(); }

    @Override protected void onStop() {
        stopCapture();
        pose.stop();
        ui.removeCallbacks(expirePin);
        ui.removeCallbacks(expireDirection);
        ui.removeCallbacks(quickWallTimeout);
        super.onStop();
    }

    @Override protected void onDestroy() {
        wallFitter.shutdownNow();
        super.onDestroy();
    }

    private void updateButtons() {
        show(listenButton, pipeline == null ? "Listen" : listening ? "Stop" : "Wait");
        listenButton.setEnabled(pipeline == null || listening);
        sonarButton.setEnabled(listening && !sonarFailed && survey == null && walk == null && quickWall == null);
        sonarButton.setAlpha(sonarButton.isEnabled() ? 1 : .55f);
        show(sonarButton, pinging ? "Stop sonar" : "Sonar");
        int awake = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        int wanted = pinging || survey != null || walk != null || quickWall != null ? awake : 0;
        if ((getWindow().getAttributes().flags & awake) != wanted) getWindow().setFlags(wanted, awake);
        updateSurvey();
        updateScope();
    }

    private void updateScope() {
        if (scope == null) return;
        double heading = pose.heading();
        SourceScan.Estimate livePin = listening && pinAtOrigin && System.nanoTime() < pinUntil
                && (!Double.isFinite(pinHeading) || Double.isFinite(heading))
                ? pin.relativeToHeading(Math.IEEEremainder(heading - pinHeading, 360)) : null;
        scope.update(range, livePin == null ? angle : Double.NaN, listening, pinging);
        if (livePin == null) {
            scope.positionedSound(Double.NaN, Double.NaN, null, Double.NaN);
            show(bearing, angleText(angle, false));
            show(bearingNote, bearingState);
        } else {
            scope.positionedSound(livePin.x, livePin.y, pinLabel,
                    Math.max(livePin.distance - livePin.low, livePin.high - livePin.distance));
            show(bearing, angleText(livePin.bearing, true));
            show(bearingNote, String.format(Locale.US, "~%.2f m · Scan pin", livePin.distance));
        }
    }

    private static String angleText(double degrees, boolean approximate) {
        if (!Double.isFinite(degrees)) return "—";
        if (Math.abs(degrees) < 1) return "0°";
        return String.format(Locale.US, "%s%.0f° %s", approximate ? "~" : "", Math.abs(degrees), degrees < 0 ? "L" : "R");
    }

    private LinearLayout vertical() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout horizontal() { return new LinearLayout(this); }

    private LinearLayout panel() {
        LinearLayout layout = vertical();
        layout.setPadding(dp(12), dp(9), dp(12), dp(10));
        layout.setBackground(surface(CARD, LINE, 15));
        return layout;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView label = new TextView(this);
        label.setText(value);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return label;
    }

    private Button button(String label, boolean main, Runnable click) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextColor(main ? BACK : INK);
        button.setTextSize(15);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x2664f1db),
                surface(main ? MINT : CARD, main ? MINT : LINE, 14), surface(Color.WHITE, Color.WHITE, 14)));
        button.setOnClickListener(view -> click.run());
        return button;
    }

    private GradientDrawable surface(int fill, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), stroke);
        return shape;
    }

    private LinearLayout.LayoutParams block(int h, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, h < 0 ? h : dp(h));
        params.topMargin = dp(top);
        return params;
    }

    private LinearLayout.LayoutParams weight() { return new LinearLayout.LayoutParams(0, -2, 1); }
    private int dp(int pixels) { return Math.round(pixels * getResources().getDisplayMetrics().density); }
}
