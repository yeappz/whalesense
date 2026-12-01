// Yeapps code
package com.whalesense;

import com.whalesense.audio.SourceScan;

public final class RoomSoundCheck {
    public static void main(String[] args) {
        SurveySession sound = new SurveySession(SurveySession.Mode.SOUND, "Bird calls");
        SurveySession echoes = new SurveySession(SurveySession.Mode.ECHO, null);
        for (int i = 0; i < SurveySession.stopCount(); i++) {
            double x = SurveySession.x(i), y = SurveySession.y(i);
            check(x == SourceScan.X[i] && y == SourceScan.Y[i], "display and fit use the surveyed marks");
            long mark = i * 10_000_000_000L;
            check(sound.begin(mark) && echoes.begin(mark), "measure each stop");
            double level = -25 - 20 * Math.log10(Math.hypot(.6 - x, .8 - y));
            check(!sound.offerSound("Bird calls", level, false, mark + 3_400_000_000L), "need repeat");
            check(sound.offerSound("Bird calls", level, false, mark + 4_500_000_000L), "consistent named source");
            double wall = 1.25 - y;
            echoes.offerEcho(wall - .005, mark + 400_000_000);
            echoes.offerEcho(wall, mark + 800_000_000);
            check(echoes.offerEcho(wall + .005, mark + 1_200_000_000), "consistent echo baseline");
        }
        SourceScan.Estimate pin = SourceScan.solve(sound.readings());
        check(pin.valid && pin.hasRange && Math.abs(pin.distance - 1) < .06 && Math.abs(pin.bearing - 36.87) < 5,
                "approximately 1 m front-right sound pin");
        SourceScan.Estimate turned = pin.relativeToHeading(90);
        check(Math.abs(turned.distance - pin.distance) < .0001 && Math.abs(turned.bearing - pin.bearing + 90) < .0001,
                "compass only rotates the measured position");
        EchoSurvey.Fit wall = EchoSurvey.fit(SourceScan.X, SourceScan.Y, echoes.readings());
        check(wall != null && Math.abs(wall.offsetMetres - 1.25) < .03, "front wall from known phone positions");
        System.out.println("PASS same-mark sound pin, compass rotation and measured wall geometry");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
