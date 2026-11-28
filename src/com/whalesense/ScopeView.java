// Yeapps code
package com.whalesense;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;

import java.util.Locale;

final class ScopeView extends View {
    private static final int NAVY = 0xff081522, MIDNIGHT = 0xff08111d;
    private static final int GRID = 0xff234754, RULER = 0xff407381;
    private static final int LABEL = 0xff9dbcc6, AQUA = 0xff56f0db, PASSIVE = 0xff9accff;
    private static final int POSITION = 0xffe1ccff;
    private static final float MAX_METRES = 5;
    private static final float[] GUIDES = {.5f, 1, 2, 3, 4, 5};
    private static final float PERSPECTIVE = .14f;
    private static final long PING_MILLIS = 420;

    private final float density;
    private final TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF panel = new RectF(), pinChip = new RectF();
    private final Path[] guides = new Path[GUIDES.length];
    private final Path pulse = new Path(), measured = new Path(), marker = new Path();
    private final Path pin = new Path(), pinHalo = new Path();
    private final Typeface type = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private Shader background;
    private float cx, cy, rx, ry;
    private boolean listening, pinging;
    private long pingStarted;
    private double range = Double.NaN, bearing = Double.NaN;
    private double pinX = Double.NaN, pinY = Double.NaN, pinUncertainty;
    private String pinLabel = "", pinCaption = "";

    ScopeView(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < guides.length; i++) guides[i] = new Path();
        setMinimumHeight((int) dp(210));
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        describe();
    }

    void update(double rangeMetres, double bearingDegrees, boolean listening, boolean pinging) {
        double measuredRange = Double.isFinite(rangeMetres) && rangeMetres > 0 && rangeMetres <= MAX_METRES
                ? rangeMetres : Double.NaN;
        double measuredBearing = Double.isFinite(bearingDegrees) && Math.abs(bearingDegrees) <= 90
                ? bearingDegrees : Double.NaN;
        boolean changedRange = Double.compare(measuredRange, range) != 0;
        boolean changedBearing = Double.compare(measuredBearing, bearing) != 0;
        if (!changedRange && !changedBearing && this.listening == listening && this.pinging == pinging) return;
        if (pinging && !this.pinging) pingStarted = SystemClock.uptimeMillis();
        boolean changedListening = this.listening != listening;
        this.listening = listening;
        this.pinging = pinging;
        range = measuredRange;
        bearing = measuredBearing;
        if (changedRange) rebuildEcho();
        if (changedRange || changedBearing || changedListening) describe();
        invalidate();
    }

    void positionedSound(double xMetres, double yMetres, String label, double uncertaintyMetres) {
        double distance = Math.hypot(xMetres, yMetres);
        boolean positioned = label != null && Double.isFinite(distance) && distance > 0 && distance <= MAX_METRES;
        double newX = positioned ? xMetres : Double.NaN;
        double newY = positioned ? yMetres : Double.NaN;
        double newUncertainty = positioned && Double.isFinite(uncertaintyMetres) && uncertaintyMetres > 0
                ? uncertaintyMetres : 0;
        String name = !positioned ? "" : label.trim().isEmpty() ? "Sound" : label.trim();
        if (Double.compare(pinX, newX) == 0 && Double.compare(pinY, newY) == 0
                && Double.compare(pinUncertainty, newUncertainty) == 0 && pinLabel.equals(name)) return;
        pinX = newX;
        pinY = newY;
        pinUncertainty = newUncertainty;
        pinLabel = name;
        pinCaption = positioned ? String.format(Locale.US, "%s · %.1f m", name, distance) : "";
        rebuildPinHalo();
        describe();
        invalidate();
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        panel.set(dp(1), dp(1), width - dp(1), height - dp(1));
        background = new LinearGradient(0, 0, width, height, NAVY, MIDNIGHT, Shader.TileMode.CLAMP);
        cx = width / 2f;
        cy = height * .484f;
        rx = Math.max(0, cx - dp(34));
        ry = Math.max(0, Math.min(height * .31f, rx * .57f));
        for (int i = 0; i < guides.length; i++) arc(guides[i], GUIDES[i] / MAX_METRES, 0, 360, 72, true);
        rebuildEcho();
        rebuildPinHalo();
    }

    private void rebuildEcho() {
        measured.rewind();
        if (Double.isFinite(range) && rx > 0) arc(measured, (float) (range / MAX_METRES), 0, 360, 72, true);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (panel.width() <= 0 || panel.height() <= 0) return;
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(background);
        canvas.drawRoundRect(panel, dp(24), dp(24), paint);
        paint.setShader(null);
        stroke(0xff254654, 1);
        canvas.drawRoundRect(panel, dp(24), dp(24), paint);
        if (rx <= 0 || ry <= 0) return;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xff0a1c2a);
        canvas.drawPath(guides[guides.length - 1], paint);
        for (int degrees = 0; degrees < 360; degrees += 45) {
            stroke(degrees % 90 == 0 ? GRID : 0xff183644, 1);
            line(canvas, degrees, .022f, 1);
        }
        for (int i = 0; i < guides.length; i++) {
            stroke(i == guides.length - 1 ? RULER : GRID, i == guides.length - 1 ? 1.3f : 1);
            canvas.drawPath(guides[i], paint);
        }
        for (int degrees = 0; degrees < 360; degrees += 15) {
            stroke(degrees % 45 == 0 ? RULER : GRID, 1);
            line(canvas, degrees, degrees % 45 == 0 ? .962f : .978f, 1);
        }

        if (pinging) drawPulse(canvas);
        if (Double.isFinite(range)) {
            stroke(0x3456f0db, 7);
            canvas.drawPath(measured, paint);
            stroke(AQUA, 2);
            canvas.drawPath(measured, paint);
        }
        if (Double.isFinite(bearing) && !Double.isFinite(pinX)) {
            drawBearing(canvas, bearing);
            if (Math.abs(bearing) < 84) drawBearing(canvas, 180 - bearing);
        }

        stroke(listening ? AQUA : RULER, 1);
        canvas.drawCircle(cx, cy, dp(4.2f), paint);
        canvas.drawLine(cx - dp(8), cy, cx - dp(5), cy, paint);
        canvas.drawLine(cx + dp(5), cy, cx + dp(8), cy, paint);
        text(canvas, "FRONT", cx, y(-1) - dp(10), LABEL, 10);
        text(canvas, "BACK", cx, y(1) + dp(15), LABEL, 10);
        text(canvas, "L", cx - rx - dp(13), cy + dp(3.5f), LABEL, 11);
        text(canvas, "R", cx + rx + dp(13), cy + dp(3.5f), LABEL, 11);
        if (rx > dp(72)) {
            rangeCaption(canvas, 1);
            if (rx > dp(105)) rangeCaption(canvas, 3);
            rangeCaption(canvas, 5);
        }
        if (Double.isFinite(pinX)) drawPositionedSound(canvas);
    }

    private void rebuildPinHalo() {
        pinHalo.rewind();
        if (!Double.isFinite(pinX) || pinUncertainty <= 0 || rx <= 0) return;
        double spread = Math.min(MAX_METRES, pinUncertainty);
        for (int i = 0; i <= 40; i++) {
            double angle = i * (2 * Math.PI / 40);
            float horizontal = (float) ((pinX + spread * Math.cos(angle)) / MAX_METRES);
            float depth = (float) (-(pinY + spread * Math.sin(angle)) / MAX_METRES);
            if (i == 0) pinHalo.moveTo(x(horizontal, depth), y(depth));
            else pinHalo.lineTo(x(horizontal, depth), y(depth));
        }
        pinHalo.close();
    }

    private void drawPositionedSound(Canvas canvas) {
        if (!pinHalo.isEmpty()) {
            canvas.save();
            canvas.clipPath(guides[guides.length - 1]);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x27e1ccff);
            canvas.drawPath(pinHalo, paint);
            stroke(0x8ae1ccff, 1.3f);
            canvas.drawPath(pinHalo, paint);
            canvas.restore();
        }
        float depth = (float) (-pinY / MAX_METRES);
        float x = x((float) (pinX / MAX_METRES), depth), y = y(depth);
        pin.rewind();
        pin.moveTo(x, y - dp(6));
        pin.lineTo(x + dp(6), y);
        pin.lineTo(x, y + dp(6));
        pin.lineTo(x - dp(6), y);
        pin.close();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(POSITION);
        canvas.drawPath(pin, paint);
        stroke(MIDNIGHT, 1.6f);
        canvas.drawPath(pin, paint);

        paint.setTypeface(type);
        paint.setTextSize(dp(11));
        String label = TextUtils.ellipsize(pinCaption, paint, Math.max(dp(8), panel.width() - dp(32)),
                TextUtils.TruncateAt.END).toString();
        float halfWidth = paint.measureText(label) * .5f + dp(7);
        float centre = Math.max(panel.left + dp(7) + halfWidth, Math.min(panel.right - dp(7) - halfWidth, x));
        float baseline = y - dp(16);
        if (baseline - dp(13) < panel.top + dp(11)) baseline = y + dp(24);
        pinChip.set(centre - halfWidth, baseline - dp(13), centre + halfWidth, baseline + dp(5));
        stroke(POSITION, .9f);
        canvas.drawLine(x, y + (baseline < y ? -dp(6) : dp(6)), centre,
                baseline < y ? pinChip.bottom : pinChip.top, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xf0181d31);
        canvas.drawRoundRect(pinChip, dp(7), dp(7), paint);
        stroke(0xff695a8d, 1);
        canvas.drawRoundRect(pinChip, dp(7), dp(7), paint);
        text(canvas, label, centre, baseline, POSITION, 11);
    }

    private void drawPulse(Canvas canvas) {
        long elapsed = Math.max(0, SystemClock.uptimeMillis() - pingStarted);
        if (elapsed >= PING_MILLIS) return;
        float progress = elapsed / (float) PING_MILLIS;
        arc(pulse, .08f + .92f * progress, 0, 360, 72, true);
        stroke(Color.argb((int) (64 * (1 - progress)), 86, 240, 219), 2);
        canvas.drawPath(pulse, paint);
        postInvalidateOnAnimation();
    }

    private void drawBearing(Canvas canvas, double angle) {
        arc(marker, 1.018f, angle - 5, angle + 5, 12, false);
        stroke(0x4d9accff, 8);
        canvas.drawPath(marker, paint);
        stroke(PASSIVE, 2.3f);
        canvas.drawPath(marker, paint);
        line(canvas, angle, 1.018f, 1.055f);
    }

    private void rangeCaption(Canvas canvas, int metres) {
        float fraction = metres / MAX_METRES;
        float forward = .5f * fraction;
        float right = .8660254f * fraction;
        text(canvas, metres + " m", x(right, forward) - dp(8), y(forward) + dp(13), LABEL, 9);
    }

    private void arc(Path path, float fraction, double start, double end, int segments, boolean close) {
        path.rewind();
        for (int i = 0; i <= segments; i++) {
            double angle = Math.toRadians(start + (end - start) * i / segments);
            float worldX = fraction * (float) Math.sin(angle);
            float worldY = -fraction * (float) Math.cos(angle);
            float x = x(worldX, worldY), y = y(worldY);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        if (close) path.close();
    }

    private void line(Canvas canvas, double degrees, float from, float to) {
        double angle = Math.toRadians(degrees);
        float horizontal = (float) Math.sin(angle), depth = -(float) Math.cos(angle);
        canvas.drawLine(x(from * horizontal, from * depth), y(from * depth),
                x(to * horizontal, to * depth), y(to * depth), paint);
    }

    private float x(float horizontal, float depth) { return cx + rx * horizontal / (1 - PERSPECTIVE * depth); }
    private float y(float depth) { return cy + ry * depth / (1 - PERSPECTIVE * depth); }
    private float dp(float size) { return size * density; }

    private void stroke(int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(color);
        paint.setStrokeWidth(dp(width));
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    private void text(Canvas canvas, String label, float x, float baseline, int color, float size) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        paint.setTypeface(type);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(dp(size));
        canvas.drawText(label, x, baseline, paint);
    }

    private void describe() {
        String description = listening ? "Acoustic scope, listening" : "Acoustic scope, idle";
        if (Double.isFinite(range)) description += String.format(Locale.US, ". Echo range %.2f metres", range);
        if (Double.isFinite(bearing) && !Double.isFinite(pinX)) {
            String side = Math.abs(bearing) < 1 ? "centred" : bearing < 0 ? "left" : "right";
            description += String.format(Locale.US, ". Lateral sound %s, %.0f degrees, front or back", side, Math.abs(bearing));
        }
        if (Double.isFinite(pinX)) {
            int degrees = Math.floorMod((int) Math.round(Math.toDegrees(Math.atan2(pinX, pinY))), 360);
            description += String.format(Locale.US, ". Positioned %s, about %.1f metres, %03d degrees from phone front",
                    pinLabel, Math.hypot(pinX, pinY), degrees);
            if (pinUncertainty > 0) description += String.format(Locale.US, ", uncertainty %.1f metres", pinUncertainty);
        }
        setContentDescription(description);
    }
}
