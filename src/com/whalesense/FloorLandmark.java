// Yeapps code
package com.whalesense;

import java.util.Objects;

final class FloorLandmark {
    enum Kind {
        DOOR("Door"), DESK("Desk"), TABLE("Table");

        final String label;

        Kind(String label) { this.label = label; }
    }

    final Kind kind;
    final double x, y;

    FloorLandmark(Kind kind, double x, double y) {
        if (!valid(x, y)) throw new IllegalArgumentException("Invalid landmark coordinates");
        this.kind = Objects.requireNonNull(kind);
        this.x = x;
        this.y = y;
    }

    static boolean valid(double x, double y) {
        return Double.isFinite(x) && Double.isFinite(y) && Math.abs(x) <= 165 && Math.abs(y) <= 165;
    }
}
