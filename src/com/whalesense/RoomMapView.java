// Yeapps code
package com.whalesense;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class RoomMapView extends View {
    interface PlacementListener { void place(double x, double y); }

    private static final int BACK = 0xff081522, DARK = 0xff08111d;
    private static final int PANEL_EDGE = 0xff254654, GRID = 0xff163445, AXIS = 0xff2b505e;
    private static final int MUTED = 0xff9dbcc6, LIGHT = 0xffe0f1f5;
    private static final int TEAL = 0xff56f0db, BLUE = 0xff9accff, AMBER = 0xffffcd83;
    private static final int SAVED_ECHO = 0xffc8a477, UNCERTAIN_ROUTE = 0xff90bfc1;
    private static final int FLOOR = 0xff0d1d2b, LANDMARK = 0xffd6b9ff;
    private static final double ISO_COS = .866, ISO_SIN = .5, ISO_TILT = .64, ISO_LIFT = .83;
    private static final double WALL_HEIGHT = 2.15;
    private static final int CIRCLE_POINTS = 32;
    private static final double[] CIRCLE_X = new double[CIRCLE_POINTS], CIRCLE_Y = new double[CIRCLE_POINTS];
    private static final double[] EMPTY = new double[0];
    private static final double[][] NO_WALLS = new double[0][];

    static {
        for (int i = 0; i < CIRCLE_POINTS; i++) {
            double phase = 2 * Math.PI * i / CIRCLE_POINTS;
            CIRCLE_X[i] = Math.cos(phase);
            CIRCLE_Y[i] = Math.sin(phase);
        }
    }

    private final float density;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panel = new RectF(), grid = new RectF(), chip = new RectF();
    private final Path arrow = new Path(), route = new Path(), mesh = new Path(), circle = new Path();
    private final DashPathEffect dash, routeDash;
    private final int tapSlop;
    private Shader background;
    private double[] stationX = EMPTY, stationY = EMPTY, echo = EMPTY, wall;
    private double[] echoX = EMPTY, echoY = EMPTY;
    private double[][] walkWalls = NO_WALLS;
    private double[][] wallFaces = NO_WALLS;
    private AcousticObjects.Candidate[] objects = AcousticObjects.NONE;
    private double objectAngle;

    void objects(AcousticObjects.Candidate[] candidates, double angle) {
        if (objects == candidates && objectAngle == angle) return;
        objects = candidates;
        objectAngle = angle;
        updateWallFaces();
        describe();
        invalidate();
    }
    private double[] referenceWall;
    private String referenceDistance;

    void separateWall(double[] segment) {
        if (Arrays.equals(referenceWall, segment)) return;
        referenceWall = segment;
        if (segment != null) {
            double dx = segment[2] - segment[0], dy = segment[3] - segment[1];
            double t = Math.max(0, Math.min(1, -(segment[0]*dx + segment[1]*dy)/(dx*dx + dy*dy)));
            referenceDistance = String.format(Locale.US, "%.2f m", Math.hypot(segment[0]+t*dx, segment[1]+t*dy));
        }
        invalidate();
    }
    private double[] forecast = EMPTY;
    private String forecastLabel = "";
    private double pinX = Double.NaN, pinY = Double.NaN, uncertainty;
    private double echoFromX = Double.NaN, echoFromY = Double.NaN, echoHitX = Double.NaN, echoHitY = Double.NaN;
    private String pinLabel = "", pinRadius = "", footer = "No measurements";
    private String hudTitle, hudStatus = "";
    private String stationaryRanges = "", stationaryDescription = "";
    private int captured, echoCount, lastEcho = -1, walkSteps;
    private boolean walking, walkMap, retrace, perspective, echoSaved, uncertainRoute, stationary;
    private List<FloorLandmark> marks = Collections.emptyList();
    private FloorLandmark.Kind placing;
    private PlacementListener placementListener;
    private boolean collectingTap;
    private float downX, downY, tapX = Float.NaN, tapY = Float.NaN;
    private float centreX, centreY, pixelsPerMetre;
    private double midX, midY, floorLeft, floorRight, floorNear, floorFar;

    RoomMapView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        dash = new DashPathEffect(new float[]{dp(3), dp(4)}, 0);
        routeDash = new DashPathEffect(new float[]{dp(9), dp(5)}, 0);
        tapSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setMinimumHeight(Math.round(dp(235)));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        describe();
    }

    void walkMode(boolean enabled) { walking = enabled; }

    void perspective(boolean enabled) {
        if (perspective == enabled) return;
        perspective = enabled;
        refresh();
    }

    void stationaryView(boolean enabled) {
        if (stationary == enabled) return;
        stationary = enabled;
        refresh();
    }

    void sonarHud(String title, String status) {
        String nextStatus = title == null || status == null ? "" : status;
        if (TextUtils.equals(hudTitle, title) && TextUtils.equals(hudStatus, nextStatus)) return;
        boolean layoutChanged = (hudTitle == null) != (title == null);
        hudTitle = title;
        hudStatus = nextStatus;
        if (layoutChanged) refresh();
        else {
            describe();
            invalidate();
        }
    }

    void wallEcho(double fromX, double fromY, double hitX, double hitY) {
        wallEcho(fromX, fromY, hitX, hitY, false);
    }

    void correction(double[] values) {
        if (values == null) values = EMPTY;
        if (Arrays.equals(forecast, values)) return;
        forecast = values;
        forecastLabel = values.length == 0 ? "" : String.format(Locale.US, "Expected %.2f m", values[4]);
        if (values.length == 8) forecastLabel += String.format(Locale.US, " · Matched %.2f m", values[5]);
        describe();
        invalidate();
    }

    void wallEcho(double fromX, double fromY, double hitX, double hitY, boolean saved) {
        if (!point(fromX, fromY, 200) || !point(hitX, hitY, 200) || Math.hypot(hitX - fromX, hitY - fromY) <= .001) {
            fromX = fromY = hitX = hitY = Double.NaN;
            saved = false;
        }
        if (Double.compare(echoFromX, fromX) == 0 && Double.compare(echoFromY, fromY) == 0
                && Double.compare(echoHitX, hitX) == 0 && Double.compare(echoHitY, hitY) == 0 && echoSaved == saved) return;
        echoFromX = fromX;
        echoFromY = fromY;
        echoHitX = hitX;
        echoHitY = hitY;
        echoSaved = saved;
        refresh();
    }

    void uncertainRoute(boolean enabled) {
        if (uncertainRoute == enabled) return;
        uncertainRoute = enabled;
        describe();
        invalidate();
    }

    void landmarks(List<FloorLandmark> marks, FloorLandmark.Kind placing, PlacementListener listener) {
        List<FloorLandmark> visible = new ArrayList<>();
        if (marks != null) {
            for (FloorLandmark mark : marks) {
                if (mark != null && mark.kind != null && point(mark.x, mark.y, 200)) visible.add(mark);
            }
        }
        this.marks = visible;
        this.placing = placing;
        this.placementListener = listener;
        refresh();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!placementArmed()) return super.onTouchEvent(event);
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                collectingTap = pixelsPerMetre > 0 && grid.contains(x, y);
                downX = x;
                downY = y;
                return collectingTap;
            case MotionEvent.ACTION_MOVE:
                if (Math.hypot(x - downX, y - downY) > tapSlop) collectingTap = false;
                return true;
            case MotionEvent.ACTION_UP:
                boolean place = collectingTap && grid.contains(x, y) && Math.hypot(x - downX, y - downY) <= tapSlop;
                collectingTap = false;
                if (place) {
                    tapX = x;
                    tapY = y;
                    performClick();
                }
                return true;
            default:
                collectingTap = false;
                return true;
        }
    }

    @Override public boolean performClick() {
        boolean clicked = super.performClick();
        float x = tapX, y = tapY;
        tapX = tapY = Float.NaN;
        if (!placementArmed() || pixelsPerMetre <= 0 || !grid.contains(x, y)) return clicked;
        double worldX = midX + (x - centreX) / pixelsPerMetre;
        double worldY = midY + (centreY - y) / pixelsPerMetre;
        if (!FloorLandmark.valid(worldX, worldY)) return clicked;
        placementListener.place(worldX, worldY);
        return true;
    }

    private boolean placementArmed() { return walkMap && !stationary && !perspective && placing != null && placementListener != null; }

    void update(double[] x, double[] y, double[] echoRanges, int capturedPoints, double[] wall,
                double pinX, double pinY, String label, double uncertainty) {
        walkMap = retrace = false;
        walkWalls = wallFaces = NO_WALLS;
        setStations(x, y, capturedPoints);
        setEchoes(stationX, stationY, echoRanges, captured);
        this.wall = validWall(wall, 100) ? Arrays.copyOf(wall, 4) : null;
        this.pinX = point(pinX, pinY) ? pinX : Double.NaN;
        this.pinY = point(pinX, pinY) ? pinY : Double.NaN;
        this.uncertainty = finitePositive(uncertainty) && Double.isFinite(this.pinX) ? uncertainty : 0;
        pinLabel = label == null || label.trim().isEmpty() ? "Sound" : label.trim();
        pinRadius = this.uncertainty > 0 ? String.format(Locale.US, "±%.1f m", this.uncertainty) : "";
        footer = captured > 0 ? walking ? echoCount + " echoes · Estimated path"
                : echoCount + " echoes · " + captured + "/" + stationX.length + " stops"
                : "No measurements";
        refresh();
    }

    void updateWalk(double[] x, double[] y, double[] echoRanges, double[] echoX, double[] echoY,
                    double[] mappedEchoRanges, double[][] wallSegments, int steps, boolean retrace) {
        walking = walkMap = true;
        this.retrace = retrace;
        walkSteps = steps;
        setStations(x, y, Integer.MAX_VALUE);
        if (echoX != null && echoY != null && mappedEchoRanges != null) {
            setEchoes(echoX, echoY, mappedEchoRanges, Integer.MAX_VALUE);
        } else {
            setEchoes(stationX, stationY, echoRanges, captured);
        }
        wall = null;
        pinX = pinY = Double.NaN;
        uncertainty = 0;
        walkWalls = wallSegments == null ? NO_WALLS : Arrays.stream(wallSegments)
                .filter(segment -> validWall(segment, 200)).map(segment -> Arrays.copyOf(segment, 4)).toArray(double[][]::new);
        updateWallFaces();
        footer = (walkSteps < 0 ? "" : counted(walkSteps, "step", "steps") + " · ")
                + counted(walkWalls.length, "fit", "fits") + " · " + counted(echoCount, "echo", "echoes");
        refresh();
    }

    private void updateWallFaces() {
        wallFaces = walkWalls;
        if (objects.length == 0 || walkWalls.length == 0) return;
        double c = Math.cos(objectAngle), s = Math.sin(objectAngle);
        List<double[]> visible = new ArrayList<>();
        for (double[] edge : walkWalls) {
            boolean furniture = false;
            for (AcousticObjects.Candidate candidate : objects) {
                if (candidate.ownsEdge(c*edge[0]+s*edge[1], c*edge[1]-s*edge[0],
                        c*edge[2]+s*edge[3], c*edge[3]-s*edge[2])) {
                    furniture = true;
                    break;
                }
            }
            if (!furniture) visible.add(edge);
        }
        wallFaces = visible.toArray(new double[visible.size()][]);
    }

    private void setStations(double[] x, double[] y, int capturedPoints) {
        int size = x == null || y == null ? 0 : Math.min(x.length, y.length);
        stationX = size == 0 ? EMPTY : Arrays.copyOf(x, size);
        stationY = size == 0 ? EMPTY : Arrays.copyOf(y, size);
        captured = Math.max(0, Math.min(capturedPoints, size));
    }

    private void setEchoes(double[] x, double[] y, double[] ranges, int limit) {
        int length = ranges == null ? 0 : Math.min(Math.min(x.length, y.length), Math.min(ranges.length, limit));
        echo = length == 0 ? EMPTY : Arrays.copyOf(ranges, length);
        echoX = length == 0 ? EMPTY : Arrays.copyOf(x, length);
        echoY = length == 0 ? EMPTY : Arrays.copyOf(y, length);
        echoCount = 0;
        lastEcho = -1;
        for (int i = 0; i < echo.length; i++) {
            if (!validEcho(i)) continue;
            echoCount++;
            lastEcho = i;
        }
    }

    private void refresh() {
        setGrid(getWidth(), getHeight());
        fitWorld();
        if (stationary) updateStationaryLabels();
        describe();
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        panel.set(dp(1), dp(1), width - dp(1), height - dp(1));
        setGrid(width, height);
        background = new LinearGradient(0, 0, width, height, BACK, DARK, Shader.TileMode.CLAMP);
        fitWorld();
    }

    private void setGrid(int width, int height) {
        float inset = dp(walkMap ? 9 : 15);
        grid.set(inset, dp(hudTitle != null ? 59 : walkMap ? 28 : 33), width - inset,
                height - dp(stationary ? 57 : walkMap ? 31 : 37));
    }

    private void fitWorld() {
        double left = -1.25, right = 1.25, near = -1.25, far = 1.25;
        for (int i = 0; i < stationX.length; i++) {
            if (!station(i)) continue;
            left = Math.min(left, stationX[i]);
            right = Math.max(right, stationX[i]);
            near = Math.min(near, stationY[i]);
            far = Math.max(far, stationY[i]);
        }
        for (int i = 0; i < echo.length; i++) {
            if (!validEcho(i)) continue;
            left = Math.min(left, echoX[i] - echo[i]);
            right = Math.max(right, echoX[i] + echo[i]);
            near = Math.min(near, echoY[i] - echo[i]);
            far = Math.max(far, echoY[i] + echo[i]);
        }
        for (double[] segment : walkWalls) {
            left = Math.min(left, Math.min(segment[0], segment[2]));
            right = Math.max(right, Math.max(segment[0], segment[2]));
            near = Math.min(near, Math.min(segment[1], segment[3]));
            far = Math.max(far, Math.max(segment[1], segment[3]));
        }
        if (walkMap && !stationary) {
            for (FloorLandmark mark : marks) {
                left = Math.min(left, mark.x);
                right = Math.max(right, mark.x);
                near = Math.min(near, mark.y);
                far = Math.max(far, mark.y);
            }
        }
        if (wall != null) {
            left = Math.min(left, Math.min(wall[0], wall[2]));
            right = Math.max(right, Math.max(wall[0], wall[2]));
            near = Math.min(near, Math.min(wall[1], wall[3]));
            far = Math.max(far, Math.max(wall[1], wall[3]));
        }
        if (Double.isFinite(echoHitX)) {
            left = Math.min(left, Math.min(echoFromX, echoHitX));
            right = Math.max(right, Math.max(echoFromX, echoHitX));
            near = Math.min(near, Math.min(echoFromY, echoHitY));
            far = Math.max(far, Math.max(echoFromY, echoHitY));
        }
        if (Double.isFinite(pinX)) {
            left = Math.min(left, pinX - uncertainty);
            right = Math.max(right, pinX + uncertainty);
            near = Math.min(near, pinY - uncertainty);
            far = Math.max(far, pinY + uncertainty);
        }
        midX = (left + right) * .5;
        midY = (near + far) * .5;
        centreX = grid.centerX();
        centreY = grid.centerY();
        float width = grid.width() - dp(walkMap || perspective ? 24 : 20);
        float height = grid.height() - dp(perspective ? 30 : walkMap ? 26 : 24);
        double spanX = right - left, spanY = far - near;
        if (perspective) {
            setFloorBounds(left, right, near, far);
            double elevation = hasWalls() ? WALL_HEIGHT * ISO_LIFT : 0;
            float markerHeadroom = walkMap && !stationary && !marks.isEmpty() ? dp(18) : 0;
            pixelsPerMetre = scale(width, height - markerHeadroom, ISO_COS * spanX + ISO_SIN * spanY,
                    ISO_TILT * (ISO_SIN * spanX + ISO_COS * spanY) + elevation);
            centreY += (float) ((elevation * pixelsPerMetre + markerHeadroom) * .5);
        } else {
            pixelsPerMetre = scale(width, height, spanX, spanY);
        }
    }

    private void setFloorBounds(double left, double right, double near, double far) {
        floorLeft = left;
        floorRight = right;
        floorNear = near;
        floorFar = far;
    }

    private static float scale(float width, float height, double spanX, double spanY) {
        return Math.max(0, Math.min(width / (float) spanX, height / (float) spanY));
    }

    private boolean hasWalls() { return wall != null || walkWalls.length != 0; }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (panel.width() <= 0 || panel.height() <= 0) return;
        fill(BACK);
        paint.setShader(background);
        canvas.drawRoundRect(panel, dp(22), dp(22), paint);
        paint.setShader(null);
        stroke(PANEL_EDGE, 1);
        canvas.drawRoundRect(panel, dp(22), dp(22), paint);
        if (pixelsPerMetre <= 0) return;
        drawFront(canvas);
        float step = scaleStep();
        if (walkMap || perspective) {
            fill(FLOOR);
            canvas.drawRoundRect(grid, dp(11), dp(11), paint);
        }
        canvas.save();
        canvas.clipRect(grid);
        float gridStep = (walkMap || perspective) && metres(step) < dp(55) ? step * 2 : step;
        if (perspective) drawSketchGrid(canvas, gridStep);
        else drawGrid(canvas, gridStep);
        drawEchoes(canvas);
        drawWall(canvas);
        for (double[] segment : wallFaces) drawWallSegment(canvas, segment, false);
        if (!stationary) drawStations(canvas);
        if (forecast.length > 0) drawForecast(canvas);
        else drawWallEcho(canvas);
        drawOrigin(canvas);
        drawSound(canvas);
        if (walkMap && !stationary) drawLandmarks(canvas);
        if (walkMap && !stationary) drawObjects(canvas);
        if (referenceWall != null) drawReferenceWall(canvas);
        canvas.restore();
        if (placementArmed()) {
            stroke(0x99d6b9ff, 1.25f);
            canvas.drawRoundRect(grid, dp(11), dp(11), paint);
        }
        drawFooter(canvas, step);
    }

    private void drawObjects(Canvas canvas) {
        double c = Math.cos(objectAngle), s = Math.sin(objectAngle);
        for (AcousticObjects.Candidate object : objects) {
            double[] points = object.outline;
            mesh.rewind();
            for (int i = 0; i < points.length; i += 2) {
                double x = c*points[i]-s*points[i+1], y = s*points[i]+c*points[i+1];
                if (i == 0) mesh.moveTo(screenX(x,y),screenY(x,y));
                else mesh.lineTo(screenX(x,y),screenY(x,y));
            }
            if (points.length > 4) mesh.close();
            stroke(LANDMARK, 2);
            paint.setPathEffect(dash);
            canvas.drawPath(mesh,paint);
            paint.setPathEffect(null);
            double x = c*object.x-s*object.y, y = s*object.x+c*object.y;
            float lift = 0;
            if (perspective) {
                // Yeapps code: A raised symbol shows the class. Only its floor outline is measured.
                lift = object.kind == AcousticObjects.DOORWAY ? dp(29) : dp(17);
                mesh.rewind();
                stroke(LANDMARK, 1.6f);
                for (int i = 0; i < points.length; i += 2) {
                    double wx = c*points[i]-s*points[i+1], wy = s*points[i]+c*points[i+1];
                    float sx = screenX(wx,wy), sy = screenY(wx,wy);
                    canvas.drawLine(sx,sy,sx,sy-lift,paint);
                    if (i == 0) mesh.moveTo(sx,sy-lift);
                    else mesh.lineTo(sx,sy-lift);
                }
                if (points.length > 4) {
                    mesh.close();
                    fill(0x50d6b9ff);
                    canvas.drawPath(mesh,paint);
                }
                stroke(LANDMARK, 2);
                canvas.drawPath(mesh,paint);
            }
            textChip(canvas,object.label(),screenX(x,y),screenY(x,y)-lift-dp(14),LANDMARK);
        }
    }

    private void drawReferenceWall(Canvas canvas) {
        float width = Math.min(dp(141), grid.width() * .48f);
        if (width < dp(86) || grid.height() < dp(124)) return;
        float left = grid.right - width - dp(5), top = grid.top + dp(5), right = grid.right - dp(5);
        fill(BACK);
        canvas.drawRoundRect(left, top, right, top + dp(77), dp(6), dp(6), paint);
        stroke(PANEL_EDGE, 1);
        canvas.drawRoundRect(left, top, right, top + dp(77), dp(6), dp(6), paint);
        caption(canvas, "Saved wall", left + dp(7), top + dp(15), LIGHT, 11, Paint.Align.LEFT);
        caption(canvas, referenceDistance, right - dp(6), top + dp(15), TEAL, 10, Paint.Align.RIGHT);
        float cx = (left + right)/2, cy = top + dp(39);
        double radius = Math.max(Math.hypot(referenceWall[0],referenceWall[1]), Math.hypot(referenceWall[2],referenceWall[3]));
        double scale = dp(17) / radius;
        stroke(TEAL, 2.5f);
        canvas.drawLine(cx+(float)(scale*referenceWall[0]), cy-(float)(scale*referenceWall[1]),
                cx+(float)(scale*referenceWall[2]), cy-(float)(scale*referenceWall[3]), paint);
        fill(LIGHT);
        canvas.drawCircle(cx, cy, dp(2.4f), paint);
        caption(canvas, "Calibration frame", left + dp(7), top + dp(70), MUTED, 10, Paint.Align.LEFT);
    }

    private void drawFront(Canvas canvas) {
        if (hudTitle != null) {
            float x = grid.left + dp(8);
            float available = Math.max(0, grid.width() - dp(16));
            caption(canvas, fitLabel(hudTitle, available, 21), x, dp(30), LIGHT, 21, Paint.Align.LEFT);
            caption(canvas, fitLabel(hudStatus, available, 12), x, dp(49), MUTED, 12, Paint.Align.LEFT);
            return;
        }
        if (perspective) {
            caption(canvas, retrace ? "3D retrace" : "3D sketch", grid.left + dp(4), dp(19), LIGHT, 12, Paint.Align.LEFT);
            caption(canvas, hasWalls() || walkMap && !stationary && !marks.isEmpty() ? "Heights illustrative" : "Unmeasured space",
                    grid.right - dp(4), dp(19), MUTED, 10, Paint.Align.RIGHT);
            return;
        }
        if (walkMap) {
            boolean armed = placementArmed();
            String title = armed ? "Place " + placing.label : retrace ? "Retrace" : "Estimated path";
            caption(canvas, title, panel.centerX(), dp(19), armed ? LANDMARK : LIGHT, 12, Paint.Align.CENTER);
            return;
        }
        float x = getWidth() * .5f - dp(22), y = dp(16);
        arrow.rewind();
        arrow.moveTo(x, y - dp(4));
        arrow.lineTo(x - dp(4), y + dp(3));
        arrow.lineTo(x + dp(4), y + dp(3));
        arrow.close();
        fill(TEAL);
        canvas.drawPath(arrow, paint);
        caption(canvas, "FRONT", x + dp(10), y + dp(4), MUTED, 10, Paint.Align.LEFT);
    }

    private void drawGrid(Canvas canvas, float step) {
        double left = midX + (grid.left - centreX) / pixelsPerMetre;
        double right = midX + (grid.right - centreX) / pixelsPerMetre;
        double near = midY + (centreY - grid.bottom) / pixelsPerMetre;
        double far = midY + (centreY - grid.top) / pixelsPerMetre;
        for (double x = Math.ceil(left / step) * step; x <= right; x += step) {
            stroke(x == 0 ? AXIS : GRID, 1);
            canvas.drawLine(px(x), grid.top, px(x), grid.bottom, paint);
        }
        for (double y = Math.ceil(near / step) * step; y <= far; y += step) {
            stroke(y == 0 ? AXIS : GRID, 1);
            canvas.drawLine(grid.left, py(y), grid.right, py(y), paint);
        }
    }

    private void drawSketchGrid(Canvas canvas, float step) {
        stroke(0xff1b3543, .8f);
        paint.setPathEffect(dash);
        for (double x = Math.ceil(floorLeft / step) * step; x <= floorRight; x += step) {
            worldLine(canvas, x, floorNear, 0, x, floorFar, 0);
        }
        for (double y = Math.ceil(floorNear / step) * step; y <= floorFar; y += step) {
            worldLine(canvas, floorLeft, y, 0, floorRight, y, 0);
        }
        paint.setPathEffect(null);
    }

    private void drawEchoes(Canvas canvas) {
        if (stationary) {
            for (int i = 0; i < echo.length; i++) {
                if (!validEcho(i)) continue;
                stroke(TEAL, i == lastEcho ? 2.15f : 1.65f);
                drawWorldCircle(canvas, echoX[i], echoY[i], echo[i], 0);
            }
            return;
        }
        int remaining = walkMap ? 10 : walking ? 18 : echoCount;
        for (int i = lastEcho; i >= 0 && remaining > 0; i--) {
            if (!validEcho(i)) continue;
            remaining--;
            if (walkMap) {
                fill(0xff83acdc);
                canvas.drawCircle(screenX(echoX[i], echoY[i]), screenY(echoX[i], echoY[i]), dp(2), paint);
            }
            int color = walkMap ? i == lastEcho ? 0x999accff : 0x439accff : i == lastEcho ? 0xb356f0db : 0x6056f0db;
            stroke(color, i == lastEcho ? 1.6f : 1);
            paint.setPathEffect(dash);
            drawWorldCircle(canvas, echoX[i], echoY[i], echo[i], 0);
        }
        paint.setPathEffect(null);
    }

    private void drawWall(Canvas canvas) {
        if (wall != null) drawWallSegment(canvas, wall, true);
    }

    private void drawWallSegment(Canvas canvas, double[] segment, boolean label) {
        if (perspective) {
            drawWallMesh(canvas, segment);
            return;
        }
        float x0 = screenX(segment[0], segment[1]), y0 = screenY(segment[0], segment[1]);
        float x1 = screenX(segment[2], segment[3]), y1 = screenY(segment[2], segment[3]);
        stroke(stationary ? 0x38c8a477 : walkMap ? 0x55ffcd83 : 0x40ffcd83, walkMap ? 9 : 8);
        canvas.drawLine(x0, y0, x1, y1, paint);
        int color = stationary ? SAVED_ECHO : AMBER;
        stroke(color, walkMap ? 4 : 2);
        canvas.drawLine(x0, y0, x1, y1, paint);
        if (label) textChip(canvas, stationary ? "Saved wall" : "Wall fit",
                (x0 + x1) * .5f, (y0 + y1) * .5f - dp(13), color);
    }

    private void drawWallMesh(Canvas canvas, double[] segment) {
        double x = segment[0], y = segment[1], endX = segment[2], endY = segment[3];
        float sx = screenX(x, y), sy = screenY(x, y), tx = screenX(endX, endY), ty = screenY(endX, endY);
        float lift = heightPixels(WALL_HEIGHT);
        mesh.rewind();
        mesh.moveTo(sx, sy);
        mesh.lineTo(tx, ty);
        mesh.lineTo(tx, ty - lift);
        mesh.lineTo(sx, sy - lift);
        mesh.close();
        fill(stationary ? 0x28c8a477 : 0x375bcddc);
        canvas.drawPath(mesh, paint);
        stroke(stationary ? 0x94c8a477 : 0xb55bcddc, 1.4f);
        canvas.drawPath(mesh, paint);
        stroke(stationary ? 0x45c8a477 : 0x675bcddc, .9f);
        for (int i = 1; i < 4; i++) {
            float cx = sx + (tx - sx) * i / 4, cy = sy + (ty - sy) * i / 4;
            canvas.drawLine(cx, cy, cx, cy - lift, paint);
        }
        stroke(stationary ? SAVED_ECHO : TEAL, 3.3f);
        canvas.drawLine(sx, sy, tx, ty, paint);
    }

    private void drawWallEcho(Canvas canvas) {
        if (!Double.isFinite(echoHitX)) return;
        float fromX = screenX(echoFromX, echoFromY), fromY = screenY(echoFromX, echoFromY);
        float hitX = screenX(echoHitX, echoHitY), hitY = screenY(echoHitX, echoHitY);
        float dx = hitX - fromX, dy = hitY - fromY, length = (float) Math.hypot(dx, dy);
        boolean prominent = hudTitle != null && !echoSaved;
        int color = stationary ? BLUE : echoSaved ? SAVED_ECHO : AMBER;
        stroke(BACK, prominent ? 6.5f : 4.8f);
        if (echoSaved) paint.setPathEffect(dash);
        canvas.drawLine(fromX, fromY, hitX, hitY, paint);
        stroke(color, prominent ? 2.4f : 1.8f);
        if (echoSaved) paint.setPathEffect(dash);
        canvas.drawLine(fromX, fromY, hitX, hitY, paint);
        paint.setPathEffect(null);
        if (length >= dp(12)) {
            float ux = dx / length, uy = dy / length;
            float tipOffset = Math.min(dp(12), length * .27f);
            float tipX = hitX - ux * tipOffset, tipY = hitY - uy * tipOffset;
            float wing = Math.min(dp(prominent ? 4.7f : 3.8f), length * .20f);
            float tail = Math.min(dp(prominent ? 8 : 6), length * .28f);
            float rearX = tipX - ux * tail, rearY = tipY - uy * tail;
            canvas.drawLine(rearX - uy * wing, rearY + ux * wing, tipX, tipY, paint);
            canvas.drawLine(rearX + uy * wing, rearY - ux * wing, tipX, tipY, paint);
        }
        float radius = dp(prominent ? 6.4f : 5.2f);
        fill(BACK);
        canvas.drawCircle(hitX, hitY, radius, paint);
        stroke(color, 1.6f);
        canvas.drawCircle(hitX, hitY, radius, paint);
        if (!echoSaved) {
            fill(color);
            canvas.drawCircle(hitX, hitY, dp(2), paint);
        }
        textChip(canvas, echoSaved ? "Saved echo" : "Matched echo", hitX, hitY + (dy >= 0 ? dp(16) : -dp(16)), color);
    }

    private void drawForecast(Canvas canvas) {
        float hx = screenX(forecast[2], forecast[3]), hy = screenY(forecast[2], forecast[3]);
        int color = forecast.length == 8 ? TEAL : BLUE;
        stroke(color, 1.7f);
        paint.setPathEffect(dash);
        canvas.drawLine(screenX(forecast[0], forecast[1]), screenY(forecast[0], forecast[1]), hx, hy, paint);
        paint.setPathEffect(null);
        canvas.drawCircle(hx, hy, dp(7), paint);
        if (forecast.length == 8) {
            fill(TEAL);
            canvas.drawCircle(screenX(forecast[6], forecast[7]), screenY(forecast[6], forecast[7]), dp(3), paint);
        }
        textChip(canvas, forecastLabel, hx, hy - dp(17), color);
    }

    private void drawStations(Canvas canvas) {
        if (walkMap) {
            drawRoute(canvas);
            drawRouteArrows(canvas);
        } else {
            for (int i = 1; i < stationX.length; i++) {
                if (!station(i - 1) || !station(i)) continue;
                stroke(i < captured ? TEAL : AXIS, 1.5f);
                if (i >= captured) paint.setPathEffect(dash);
                worldLine(canvas, stationX[i - 1], stationY[i - 1], 0, stationX[i], stationY[i], 0);
                paint.setPathEffect(null);
            }
        }
        if (walking) {
            int current = captured - 1;
            while (current >= 0 && !station(current)) current--;
            if (current > 0) {
                float x = screenX(stationX[current], stationY[current]), y = screenY(stationX[current], stationY[current]);
                int color = routeColor();
                fill(color);
                canvas.drawCircle(x, y, dp(4), paint);
                textChip(canvas, "Last position", x, y - dp(12), color);
            }
            return;
        }
        for (int i = 0; i < stationX.length; i++) {
            if (!station(i) || (stationX[i] == 0 && stationY[i] == 0)) continue;
            float x = screenX(stationX[i], stationY[i]), y = screenY(stationX[i], stationY[i]);
            fill(BACK);
            canvas.drawCircle(x, y, dp(5), paint);
            stroke(i < captured ? TEAL : AXIS, 1.5f);
            canvas.drawCircle(x, y, dp(5), paint);
            caption(canvas, Integer.toString(i + 1), x, y - dp(8), i < captured ? LIGHT : MUTED, 9, Paint.Align.CENTER);
        }
    }

    private void drawRoute(Canvas canvas) {
        route.rewind();
        boolean connected = false;
        for (int i = 0; i < captured; i++) {
            if (!station(i)) {
                connected = false;
                continue;
            }
            float x = screenX(stationX[i], stationY[i]), y = screenY(stationX[i], stationY[i]);
            if (connected) route.lineTo(x, y);
            else route.moveTo(x, y);
            connected = true;
        }
        stroke(0xe5081522, 7);
        paint.setStrokeJoin(Paint.Join.ROUND);
        if (uncertainRoute) paint.setPathEffect(routeDash);
        canvas.drawPath(route, paint);
        stroke(routeColor(), 3.2f);
        if (uncertainRoute) paint.setPathEffect(routeDash);
        canvas.drawPath(route, paint);
    }

    private int routeColor() { return walkMap && uncertainRoute ? UNCERTAIN_ROUTE : retrace ? BLUE : TEAL; }

    private void drawRouteArrows(Canvas canvas) {
        float toArrow = dp(21);
        int direction = retrace ? -1 : 1;
        stroke(uncertainRoute ? MUTED : LIGHT, 1.6f);
        for (int i = retrace ? captured - 1 : 0; i + direction >= 0 && i + direction < captured; i += direction) {
            int next = i + direction;
            if (!station(i) || !station(next)) {
                toArrow = dp(21);
                continue;
            }
            float x = screenX(stationX[i], stationY[i]), y = screenY(stationX[i], stationY[i]);
            float dx = screenX(stationX[next], stationY[next]) - x, dy = screenY(stationX[next], stationY[next]) - y;
            float length = (float) Math.hypot(dx, dy);
            if (length == 0) continue;
            float ux = dx / length, uy = dy / length;
            for (; toArrow <= length; toArrow += dp(48)) {
                float tipX = x + ux * toArrow, tipY = y + uy * toArrow;
                float backX = tipX - ux * dp(6), backY = tipY - uy * dp(6);
                canvas.drawLine(backX - uy * dp(4), backY + ux * dp(4), tipX, tipY, paint);
                canvas.drawLine(backX + uy * dp(4), backY - ux * dp(4), tipX, tipY, paint);
            }
            toArrow -= length;
        }
    }

    private void drawLandmarks(Canvas canvas) {
        for (FloorLandmark mark : marks) {
            float x = screenX(mark.x, mark.y), y = screenY(mark.x, mark.y);
            if (perspective) {
                drawLandmarkMesh(canvas, mark, x, y);
                continue;
            }
            fill(BACK);
            canvas.drawCircle(x, y, dp(11), paint);
            stroke(LANDMARK, 1.55f);
            canvas.drawCircle(x, y, dp(11), paint);
            switch (mark.kind) {
                case DOOR:
                    canvas.drawRect(x - dp(4.5f), y - dp(6), x + dp(3.5f), y + dp(6), paint);
                    canvas.drawLine(x + dp(3.5f), y - dp(6), x + dp(6), y - dp(2), paint);
                    canvas.drawLine(x + dp(6), y - dp(2), x + dp(6), y + dp(4), paint);
                    break;
                case DESK:
                    canvas.drawRect(x - dp(6), y - dp(4), x + dp(6), y, paint);
                    canvas.drawLine(x - dp(5), y, x - dp(5), y + dp(5), paint);
                    canvas.drawLine(x + dp(5), y, x + dp(5), y + dp(5), paint);
                    break;
                case TABLE:
                    canvas.drawCircle(x, y, dp(4.2f), paint);
                    canvas.drawLine(x - dp(7), y, x - dp(5), y, paint);
                    canvas.drawLine(x + dp(5), y, x + dp(7), y, paint);
                    canvas.drawLine(x, y - dp(7), x, y - dp(5), paint);
                    canvas.drawLine(x, y + dp(5), x, y + dp(7), paint);
                    break;
            }
            textChip(canvas, mark.kind.label, x, y + dp(19), LANDMARK);
        }
    }

    private void drawLandmarkMesh(Canvas canvas, FloorLandmark mark, float sx, float sy) {
        double x = mark.x, y = mark.y;
        double unit = Math.max(dp(13) / pixelsPerMetre, Math.min(1, dp(25) / pixelsPerMetre));
        fill(LANDMARK);
        canvas.drawCircle(sx, sy, dp(2), paint);
        stroke(LANDMARK, 1.5f);
        switch (mark.kind) {
            case DOOR:
                double left = x - .34 * unit, right = x + .34 * unit, top = 1.21 * unit;
                worldLine(canvas, left, y, 0, left, y, top);
                worldLine(canvas, left, y, top, right, y, top);
                worldLine(canvas, right, y, top, right, y, 0);
                worldLine(canvas, left, y, top, x + .03 * unit, y + .32 * unit, top * .90);
                worldLine(canvas, x + .03 * unit, y + .32 * unit, top * .90, x + .03 * unit, y + .32 * unit, 0);
                break;
            case DESK:
                double a = x - .49 * unit, b = x + .49 * unit;
                double near = y - .27 * unit, far = y + .27 * unit, height = .64 * unit;
                worldLine(canvas, a, near, height, b, near, height);
                worldLine(canvas, b, near, height, b, far, height);
                worldLine(canvas, b, far, height, a, far, height);
                worldLine(canvas, a, far, height, a, near, height);
                worldLine(canvas, a, near, height, a, near, 0);
                worldLine(canvas, b, near, height, b, near, 0);
                worldLine(canvas, b, far, height, b, far, 0);
                break;
            case TABLE:
                double radius = .35 * unit, tableTop = .62 * unit;
                drawWorldCircle(canvas, x, y, radius, tableTop);
                worldLine(canvas, x - radius, y, tableTop, x - radius, y, 0);
                worldLine(canvas, x + radius, y, tableTop, x + radius, y, 0);
                worldLine(canvas, x, y - radius, tableTop, x, y - radius, 0);
                break;
        }
        textChip(canvas, mark.kind.label, sx, sy + dp(15), LANDMARK);
    }

    private void drawOrigin(Canvas canvas) {
        int start = 0;
        if (walkMap) {
            while (start < captured && !station(start)) start++;
            if (start == captured) return;
        }
        double worldX = walkMap ? stationX[start] : 0, worldY = walkMap ? stationY[start] : 0;
        float x = screenX(worldX, worldY), y = screenY(worldX, worldY);
        chip.set(x - dp(5), y - dp(8), x + dp(5), y + dp(8));
        fill(BACK);
        canvas.drawRoundRect(chip, dp(2), dp(2), paint);
        stroke(LIGHT, 1.4f);
        canvas.drawRoundRect(chip, dp(2), dp(2), paint);
        canvas.drawLine(x - dp(1.4f), y + dp(5), x + dp(1.4f), y + dp(5), paint);
        textChip(canvas, walking && !stationary ? "Start" : "Phone", x, y + dp(19), LIGHT);
    }

    private void drawSound(Canvas canvas) {
        if (!Double.isFinite(pinX)) return;
        float x = screenX(pinX, pinY), y = screenY(pinX, pinY);
        if (uncertainty > 0) {
            fill(0x1e9accff);
            drawWorldCircle(canvas, pinX, pinY, uncertainty, 0);
            stroke(0xa09accff, 1.5f);
            paint.setPathEffect(dash);
            drawWorldCircle(canvas, pinX, pinY, uncertainty, 0);
            paint.setPathEffect(null);
        }
        fill(BLUE);
        canvas.drawCircle(x, y, dp(5), paint);
        fill(BACK);
        canvas.drawCircle(x, y, dp(2), paint);
        textChip(canvas, pinRadius.isEmpty() ? pinLabel : pinLabel + "  " + pinRadius, x, y - dp(15), BLUE);
    }

    private void drawFooter(Canvas canvas, float step) {
        float left = grid.left + dp(1), y = grid.bottom + dp(12), right = left + metres(step);
        stroke(MUTED, 1);
        canvas.drawLine(left, y, right, y, paint);
        canvas.drawLine(left, y - dp(2), left, y + dp(2), paint);
        canvas.drawLine(right, y - dp(2), right, y + dp(2), paint);
        String units = (step == .5f ? "0.5" : Integer.toString((int) step)) + " m";
        caption(canvas, units, (left + right) * .5f, y + dp(14), MUTED, 10, Paint.Align.CENTER);
        if (stationary) {
            float available = Math.max(0, grid.right - right - dp(8));
            String ranges = echoCount == 0 ? "No confirmed ranges" : stationaryRanges;
            int rangeSize = echoCount == 0 || echoCount > 2 ? 14 : 18;
            caption(canvas, fitLabel(ranges, available, rangeSize), grid.right, y + dp(10), echoCount == 0 ? MUTED : TEAL, rangeSize, Paint.Align.RIGHT);
            String direction = stationaryDirection();
            String note = hasWalls() ? direction.isEmpty() ? "Saved wall" : "Saved wall · " + direction : direction;
            caption(canvas, fitLabel(note, available, 12), grid.right, y + dp(30), MUTED, 12, Paint.Align.RIGHT);
        } else if (hudTitle == null) {
            caption(canvas, footer, grid.right, y + dp(8), MUTED, 10, Paint.Align.RIGHT);
        } else {
            String summary = counted(wallFaces.length, "wall", "walls") + " · " + counted(echoCount, "echo", "echoes");
            if (walkSteps > 0 && echoCount > 0) summary += " · " + counted(objects.length, "possible object", "possible objects");
            caption(canvas, summary, grid.right, y + dp(2), LIGHT, 10, Paint.Align.RIGHT);
            caption(canvas, hasWalls() ? "Heights illustrative" : "Unmeasured space",
                    grid.right, y + dp(16), MUTED, 9, Paint.Align.RIGHT);
        }
    }

    private String stationaryDirection() {
        if (forecast.length > 0) return forecast.length == 8 ? "Matched direction" : "Predicted direction";
        if (echoCount == 0) return "";
        if (!Double.isFinite(echoHitX) || echoSaved) return "Direction unknown";
        return echoCount > 1 ? "Other directions unknown" : "Matched direction";
    }

    private void updateStationaryLabels() {
        StringBuilder visible = new StringBuilder(), spoken = new StringBuilder();
        int skip = Math.max(0, echoCount - 4);
        for (int i = 0; i < echo.length; i++) {
            if (!validEcho(i)) continue;
            String range = String.format(Locale.US, "%.2f", echo[i]);
            if (spoken.length() != 0) spoken.append(", ");
            spoken.append(range).append(" metres");
            if (skip > 0) { skip--; continue; }
            if (visible.length() != 0) visible.append(" · ");
            visible.append(range).append(" m");
        }
        stationaryRanges = visible.toString();
        stationaryDescription = spoken.toString();
    }

    private String fitLabel(String value, float available, int sp) {
        paint.setTextSize(dp(sp));
        return TextUtils.ellipsize(value, paint, available, TextUtils.TruncateAt.END).toString();
    }

    private void textChip(Canvas canvas, String label, float x, float y, int color) {
        paint.setTextSize(dp(10));
        CharSequence visible = TextUtils.ellipsize(label, paint, Math.max(dp(5), grid.width() - dp(15)), TextUtils.TruncateAt.END);
        float half = paint.measureText(visible, 0, visible.length()) * .5f + dp(5);
        x = Math.max(grid.left + half, Math.min(grid.right - half, x));
        y = Math.max(grid.top + dp(8), Math.min(grid.bottom - dp(8), y));
        chip.set(x - half, y - dp(8), x + half, y + dp(8));
        fill(0xe8081522);
        canvas.drawRoundRect(chip, dp(6), dp(6), paint);
        caption(canvas, visible.toString(), x, y + dp(3.5f), color, 10, Paint.Align.CENTER);
    }

    private void describe() {
        String status = stationary ? "Phone. " + (echoCount == 0 ? "No confirmed ranges" : "Measured ranges: " + stationaryDescription)
                : walkMap ? (retrace ? "Retrace recorded route from last position to start. " : "Estimated path. ")
                + (walkSteps < 0 ? "" : counted(walkSteps, "step", "steps") + ". ")
                + counted(wallFaces.length, "fitted wall segment", "fitted wall segments") + ". "
                + counted(echoCount, "mapped echo", "mapped echoes")
                : "Measured room map. " + footer;
        if (!stationary && lastEcho >= 0) status += String.format(Locale.US, ". Latest echo %.2f metres", echo[lastEcho]);
        if (stationary) {
            String direction = stationaryDirection();
            if (!direction.isEmpty()) status += ". " + direction;
            if (hasWalls()) status += ". Saved wall estimate";
        } else if (wall != null) status += ". Estimated wall";
        if (forecast.length > 0) status += ". " + forecastLabel;
        if (referenceWall != null) status += ". Separate calibration view. Saved wall " + referenceDistance + " from its starting mic.";
        if (forecast.length == 0 && Double.isFinite(echoHitX)) status += String.format(Locale.US,
                ". %s. Fitted reflection, about %.2f metres from measurement point",
                echoSaved ? "Saved echo" : "Matched echo", Math.hypot(echoHitX - echoFromX, echoHitY - echoFromY));
        if (Double.isFinite(pinX)) status += ". Approximate " + pinLabel + (pinRadius.isEmpty() ? "" : " " + pinRadius);
        if (walkMap && !stationary) {
            if (uncertainRoute) status += ". Route alignment uncertain";
            for (AcousticObjects.Candidate object : objects) status += ". " + object.label();
            for (FloorLandmark mark : marks) status += ". User-marked " + mark.kind.label;
        }
        if (perspective) {
            status = "3D sketch. " + status + ". Unmarked space is unmeasured";
            if (hasWalls() || walkMap && !stationary && !marks.isEmpty()) status += ". Heights are illustrative";
        }
        if (hudTitle != null) status = hudTitle + ". " + (hudStatus.isEmpty() ? "" : hudStatus + ". ") + status;
        if (placementArmed()) status += ". Tap the map to place " + placing.label;
        setContentDescription(status);
    }

    private static String counted(int count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }

    private float scaleStep() {
        float step = pixelsPerMetre > dp(78) ? .5f : 1;
        while (metres(step) < dp(28)) step *= 2;
        return step;
    }

    private float px(double x) { return centreX + (float) (x - midX) * pixelsPerMetre; }
    private float py(double y) { return centreY - (float) (y - midY) * pixelsPerMetre; }
    private float screenX(double x, double y) {
        return perspective ? centreX + (float) ((x - midX) * ISO_COS + (y - midY) * ISO_SIN) * pixelsPerMetre : px(x);
    }

    private float screenY(double x, double y) {
        return perspective ? centreY + (float) (((x - midX) * ISO_SIN - (y - midY) * ISO_COS) * ISO_TILT)
                * pixelsPerMetre : py(y);
    }

    private float heightPixels(double value) { return (float) (value * ISO_LIFT) * pixelsPerMetre; }

    private void worldLine(Canvas canvas, double x, double y, double z, double tx, double ty, double tz) {
        canvas.drawLine(screenX(x, y), screenY(x, y) - heightPixels(z),
                screenX(tx, ty), screenY(tx, ty) - heightPixels(tz), paint);
    }

    private void drawWorldCircle(Canvas canvas, double x, double y, double radius, double height) {
        if (!perspective) {
            canvas.drawCircle(px(x), py(y), metres(radius), paint);
            return;
        }
        circle.rewind();
        float lift = heightPixels(height);
        for (int i = 0; i < CIRCLE_POINTS; i++) {
            double ringX = x + radius * CIRCLE_X[i], ringY = y + radius * CIRCLE_Y[i];
            float sx = screenX(ringX, ringY), sy = screenY(ringX, ringY) - lift;
            if (i == 0) circle.moveTo(sx, sy);
            else circle.lineTo(sx, sy);
        }
        circle.close();
        canvas.drawPath(circle, paint);
    }

    private float metres(double value) { return (float) value * pixelsPerMetre; }
    private float dp(float value) { return value * density; }
    private boolean station(int index) { return point(stationX[index], stationY[index], walkMap ? 200 : 100); }
    private boolean validEcho(int index) { return point(echoX[index], echoY[index], walkMap ? 200 : 100) && finitePositive(echo[index]); }
    private static boolean point(double x, double y) { return point(x, y, 100); }
    private static boolean point(double x, double y, double limit) { return Math.abs(x) <= limit && Math.abs(y) <= limit; }
    private static boolean finitePositive(double value) { return value > 0 && value <= 100; }
    private static boolean validWall(double[] wall, double limit) {
        return wall != null && wall.length == 4 && point(wall[0], wall[1], limit) && point(wall[2], wall[3], limit)
                && Math.hypot(wall[2] - wall[0], wall[3] - wall[1]) > .001;
    }

    private void fill(int color) {
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
    }

    private void stroke(int color, float width) {
        paint.setPathEffect(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(width));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(color);
    }

    private void caption(Canvas canvas, String label, float x, float baseline, int color, float size, Paint.Align align) {
        fill(color);
        paint.setTextSize(dp(size));
        paint.setTextAlign(align);
        canvas.drawText(label, x, baseline, paint);
    }
}
