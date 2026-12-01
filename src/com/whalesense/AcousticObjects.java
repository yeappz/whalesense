// Yeapps code
package com.whalesense;

import java.util.ArrayList;
import java.util.List;

final class AcousticObjects {
    static final int DOORWAY = 1, DESK_OR_TABLE = 2;
    static final Candidate[] NONE = new Candidate[0];
    private static final double RANGE_ERROR = .10, SEPARATION = .24, CORNER_ERROR = .18;

    static final class Candidate {
        final int kind;
        final double[] outline;
        final double x, y;

        Candidate(int kind, double... outline) {
            this.kind = kind;
            this.outline = outline;
            double sx = 0, sy = 0;
            for (int i = 0; i < outline.length; i += 2) { sx += outline[i]; sy += outline[i+1]; }
            x = 2 * sx / outline.length;
            y = 2 * sy / outline.length;
        }

        String label() { return kind == DOORWAY ? "Possible doorway" : "Possible desk/table"; }

        boolean ownsEdge(double ax, double ay, double bx, double by) {
            if (kind != DESK_OR_TABLE) return false;
            for (int i = 0; i < outline.length; i += 2) {
                int j = (i + 2) % outline.length;
                boolean forward = Math.hypot(ax-outline[i],ay-outline[i+1]) <= CORNER_ERROR
                        && Math.hypot(bx-outline[j],by-outline[j+1]) <= CORNER_ERROR;
                boolean reverse = Math.hypot(bx-outline[i],by-outline[i+1]) <= CORNER_ERROR
                        && Math.hypot(ax-outline[j],ay-outline[j+1]) <= CORNER_ERROR;
                if (forward || reverse) return true;
            }
            return false;
        }
    }

    private static final class Edge {
        final double ax, ay, bx, by, ux, uy, length;
        final double[] low = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        final double[] high = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        final List<double[]> hits = new ArrayList<>();

        Edge(double[] wall) {
            ax = wall[0]; ay = wall[1]; bx = wall[2]; by = wall[3];
            length = Math.hypot(bx-ax, by-ay);
            ux = (bx-ax)/length; uy = (by-ay)/length;
        }

        double along(double x, double y) { return (x-ax)*ux + (y-ay)*uy; }
        double side(double x, double y) { return -(x-ax)*uy + (y-ay)*ux; }
        double x(double t, double n) { return ax+t*ux-n*uy; }
        double y(double t, double n) { return ay+t*uy+n*ux; }

        boolean supported(double side) {
            int i = side < 0 ? 0 : 1;
            return high[i]-low[i] >= SEPARATION;
        }

        void record(double t, double side) {
            int i = side < 0 ? 0 : 1;
            low[i] = Math.min(low[i],t);
            high[i] = Math.max(high[i],t);
            hits.add(new double[]{t,side});
        }

        Edge part(double start, double end) {
            Edge e = new Edge(new double[]{x(start,0),y(start,0),x(end,0),y(end,0)});
            for (double[] hit : hits) if (hit[0] >= start-.025 && hit[0] <= end+.025) e.record(hit[0]-start,hit[1]);
            return e;
        }

        boolean facesOutside(double x, double y) { return supported(-side(x,y)); }

        boolean joins(double x1, double y1, double x2, double y2) {
            return Math.hypot(ax-x1, ay-y1) <= CORNER_ERROR && Math.hypot(bx-x2, by-y2) <= CORNER_ERROR
                    || Math.hypot(bx-x1, by-y1) <= CORNER_ERROR && Math.hypot(ax-x2, ay-y2) <= CORNER_ERROR;
        }
    }

    static Candidate[] detect(double[][] walls, double[] x, double[] y, double[] ranges, double[] pathX, double[] pathY) {
        if (walls == null || walls.length == 0 || x == null || y == null || ranges == null
                || x.length != ranges.length || y.length != ranges.length || pathX == null || pathY == null
                || pathX.length < 2 || pathX.length != pathY.length) return NONE;
        for (int i = 0; i < pathX.length; i++) {
            if (!Double.isFinite(pathX[i]) || !Double.isFinite(pathY[i])) return NONE;
        }
        List<Edge> edges = new ArrayList<>();
        for (double[] w : walls) {
            if (w == null || w.length != 4) continue;
            Edge e = new Edge(w);
            if (Double.isFinite(e.length) && e.length >= SEPARATION) edges.add(e);
        }
        for (int i = 0; i < ranges.length; i++) {
            if (!(ranges[i] >= .45 && ranges[i] <= 5)) continue;
            Edge only = null;
            for (Edge e : edges) {
                double t = e.along(x[i],y[i]);
                if (!(t >= -.025 && t <= e.length+.025 && Math.abs(Math.abs(e.side(x[i],y[i]))-ranges[i]) <= RANGE_ERROR)) continue;
                if (only != null) { only = null; break; }
                only = e;
            }
            if (only != null) only.record(only.along(x[i],y[i]),only.side(x[i],y[i]));
        }
        List<Candidate> found = new ArrayList<>();
        // Yeapps code: The line fitter can span a door-sized sampling gap. Test its actual contact positions.
        for (Edge e : edges) {
            e.hits.sort((a,b) -> Double.compare(a[0],b[0]));
            for (int i = 1; i < e.hits.size(); i++) {
                double lo = e.hits.get(i-1)[0], hi = e.hits.get(i)[0];
                if (hi-lo < .65 || hi-lo > 1.30 || lo < SEPARATION || e.length-hi < SEPARATION) continue;
                List<Edge> other = new ArrayList<>(edges);
                other.remove(e);
                Candidate c = doorway(e.part(0,lo),e.part(hi,e.length),1,other,x,y,ranges,pathX,pathY);
                if (c != null && !alreadyFound(found,c)) found.add(c);
            }
        }
        for (int i = 0; i < edges.size(); i++) for (int j = i+1; j < edges.size(); j++) {
            Edge a = edges.get(i), b = edges.get(j);
            double alignment = a.ux*b.ux + a.uy*b.uy;
            if (Math.abs(alignment) < .990) continue;
            double n0 = a.side(b.ax,b.ay), n1 = a.side(b.bx,b.by);
            Candidate c;
            if (Math.max(Math.abs(n0),Math.abs(n1)) <= .10) {
                c = doorway(a,b,alignment,edges,x,y,ranges,pathX,pathY);
            } else {
                c = furniture(a,b,edges,pathX,pathY);
            }
            if (c != null && !alreadyFound(found,c)) found.add(c);
        }
        return found.toArray(new Candidate[found.size()]);
    }

    static double[][] openDoorways(double[][] walls, Candidate[] objects) {
        if (objects.length == 0) return walls;
        List<double[]> visible = new ArrayList<>();
        for (double[] w : walls) {
            Edge e = new Edge(w);
            List<double[]> gaps = new ArrayList<>();
            for (Candidate c : objects) {
                if (c.kind != DOORWAY) continue;
                double[] p = c.outline;
                if (Math.abs(e.side(p[0],p[1])) > .10 || Math.abs(e.side(p[2],p[3])) > .10) continue;
                double t = e.along(p[0],p[1]), u = e.along(p[2],p[3]);
                double lo = Math.max(0,Math.min(t,u)), hi = Math.min(e.length,Math.max(t,u));
                if (hi-lo > .04) gaps.add(new double[]{lo,hi});
            }
            if (gaps.isEmpty()) { visible.add(w); continue; }
            gaps.sort((a,b) -> Double.compare(a[0],b[0]));
            double start = 0;
            for (double[] gap : gaps) {
                if (gap[0]-start >= .05) visible.add(new double[]{e.x(start,0),e.y(start,0),e.x(gap[0],0),e.y(gap[0],0)});
                start = Math.max(start,gap[1]);
            }
            if (e.length-start >= .05) visible.add(new double[]{e.x(start,0),e.y(start,0),e.bx,e.by});
        }
        return visible.toArray(new double[visible.size()][]);
    }

    private static boolean alreadyFound(List<Candidate> found, Candidate next) {
        for (Candidate c : found) if (c.kind == next.kind && Math.hypot(c.x-next.x,c.y-next.y)<.25) return true;
        return false;
    }

    private static Candidate doorway(Edge a, Edge b, double alignment, List<Edge> edges, double[] x, double[] y,
                                     double[] ranges, double[] pathX, double[] pathY) {
        double t0 = a.along(b.ax,b.ay), t1 = a.along(b.bx,b.by);
        double left, right;
        // Yeapps code: Use the interval between disjoint finite segments, in either endpoint order.
        if (Math.max(t0,t1) <= 0) { left = Math.max(t0,t1); right = 0; }
        else if (Math.min(t0,t1) >= a.length) { left = a.length; right = Math.min(t0,t1); }
        else return null;
        double width = right-left;
        if (width < .65 || width > 1.30) return null;
        for (Edge e : edges) {
            if (e == a || e == b) continue;
            double p = a.along(e.ax,e.ay), q = a.along(e.bx,e.by);
            if (Math.abs(a.side(e.ax,e.ay)) <= .12 && Math.abs(a.side(e.bx,e.by)) <= .12
                    && Math.min(p,q) < right-.10 && Math.max(p,q) > left+.10) return null;
        }
        if (!crossedGap(a,left,right,pathX,pathY)) return null;
        boolean supported = false;
        for (int i = 0; i < ranges.length; i++) {
            double t = a.along(x[i],y[i]), side = a.side(x[i],y[i]), distance = Math.abs(side);
            if (!(t > left+.10 && t < right-.10 && distance >= .45 && ranges[i] >= .45 && ranges[i] <= 5)) continue;
            if (Math.abs(distance-ranges[i]) <= RANGE_ERROR) return null;
            if (supported || ranges[i] < distance+.30 || !a.supported(side) || !b.supported(side*alignment)) continue;
            for (int j = 0; j < i; j++) {
                double previous = a.along(x[j],y[j]), previousSide = a.side(x[j],y[j]);
                double depth = Math.abs(previousSide);
                if (previous > left+.10 && previous < right-.10 && side*previousSide > 0 && depth >= .45
                        && ranges[j] >= depth+.30 && ranges[j] <= 5
                        && Math.hypot(x[i]-x[j],y[i]-y[j]) >= SEPARATION) supported = true;
            }
        }
        return supported ? new Candidate(DOORWAY,a.x(left,0),a.y(left,0),a.x(right,0),a.y(right,0)) : null;
    }

    private static boolean crossedGap(Edge a, double left, double right, double[] pathX, double[] pathY) {
        double initial = a.side(pathX[0],pathY[0]);
        int side = Math.abs(initial) >= .12 ? (int)Math.signum(initial) : 0;
        boolean through = false;
        for (int i = 1; i < pathX.length; i++) {
            double u = a.side(pathX[i-1],pathY[i-1]), v = a.side(pathX[i],pathY[i]);
            if (Math.hypot(pathX[i]-pathX[i-1],pathY[i]-pathY[i-1]) > 1.3) {
                side = 0; through = false;
            } else if (u*v <= 0 && u != v) {
                double fraction = u/(u-v);
                double t = a.along(pathX[i-1]+fraction*(pathX[i]-pathX[i-1]),pathY[i-1]+fraction*(pathY[i]-pathY[i-1]));
                through = t > left+.12 && t < right-.12;
            }
            if (Math.abs(v) < .12) continue;
            if (side*v < 0 && through) return true;
            side = (int)Math.signum(v);
            through = false;
        }
        return false;
    }

    private static Candidate furniture(Edge a, Edge b, List<Edge> edges, double[] pathX, double[] pathY) {
        double depth = (a.side(b.ax,b.ay)+a.side(b.bx,b.by))*.5;
        double shortSide = Math.min(a.length,Math.abs(depth)), longSide = Math.max(a.length,Math.abs(depth));
        if (shortSide < .45 || shortSide > 1.40 || longSide < .65 || longSide > 2.4) return null;
        double cx = a.x(a.length*.5,depth*.5), cy = a.y(a.length*.5,depth*.5);
        double dx = a.x(0,depth), dy = a.y(0,depth), ex = a.x(a.length,depth), ey = a.y(a.length,depth);
        if (!b.joins(dx,dy,ex,ey) || !a.facesOutside(cx,cy) || !b.facesOutside(cx,cy)) return null;
        boolean left = false, right = false;
        for (Edge e : edges) {
            if (e == a || e == b || !e.facesOutside(cx,cy) || Math.abs(e.ux*a.ux+e.uy*a.uy) > .15) continue;
            left |= e.joins(a.ax,a.ay,dx,dy);
            right |= e.joins(a.bx,a.by,ex,ey);
        }
        if (!left || !right) return null;
        double bottom = Math.min(0,depth)+.10, top = Math.max(0,depth)-.10;
        for (int i = 1; i < pathX.length; i++) {
            double x0 = a.along(pathX[i-1],pathY[i-1]), x1 = a.along(pathX[i],pathY[i]);
            double y0 = a.side(pathX[i-1],pathY[i-1]), y1 = a.side(pathX[i],pathY[i]);
            if (enters(x0,y0,x1,y1,.10,a.length-.10,bottom,top)) return null;
        }
        return new Candidate(DESK_OR_TABLE,a.ax,a.ay,a.bx,a.by,ex,ey,dx,dy);
    }

    private static boolean enters(double x0,double y0,double x1,double y1,double minX,double maxX,double minY,double maxY) {
        double start = 0, end = 1;
        if (x0 == x1) { if (x0 < minX || x0 > maxX) return false; }
        else {
            double a = (minX-x0)/(x1-x0), b = (maxX-x0)/(x1-x0);
            start = Math.max(start,Math.min(a,b)); end = Math.min(end,Math.max(a,b));
        }
        if (y0 == y1) { if (y0 < minY || y0 > maxY) return false; }
        else {
            double a = (minY-y0)/(y1-y0), b = (maxY-y0)/(y1-y0);
            start = Math.max(start,Math.min(a,b)); end = Math.min(end,Math.max(a,b));
        }
        return start <= end;
    }

    private AcousticObjects() { }
}
