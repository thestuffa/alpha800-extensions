package alphaext.climbs;

import java.util.ArrayList;
import java.util.List;

/**
 * The elevation of the road ahead every {@link #STEP_M}, smoothed, and the climbs on it. Distance 0 is the rider.
 */
final class Profile {
    static final double STEP_M = 20;
    /** Terrain models bump up and down along roads on hillsides: average over about this much road. */
    static final double SMOOTH_M = 160;
    /** A climb ends where the road has dropped this much below its top. */
    static final double DROP_M = 10;
    static final double MIN_GAIN_M = 25;
    static final double MIN_LENGTH_M = 250;
    static final double MIN_GRADE = 0.03;
    /** Road rising less than this over {@link #STEEP_OVER_M} before a climb isn't part of it yet. */
    static final double LEAD_IN_GRADE = 0.02;
    /** Steepest grade is measured over this much road. */
    static final double STEEP_OVER_M = 100;
    /** A climb starting this close counts as the one being ridden. */
    static final double ON_CLIMB_M = 30;

    static final class Climb {
        final double start;
        final double end;
        final double gain;
        final double steepest;

        Climb(double start, double end, double gain, double steepest) {
            this.start = start;
            this.end = end;
            this.gain = gain;
            this.steepest = steepest;
        }

        double length() { return end - start; }

        /** Average grade, as a fraction. */
        double grade() { return gain / length(); }
    }

    final double[] distance;
    final double[] elevation;
    final List<Climb> climbs;
    /** Where the guess of the road gets unsure (NaN when it doesn't), copied from the path. */
    final double unsureFrom;

    Profile(double[] distance, double[] elevation, double unsureFrom) {
        this.distance = distance;
        this.elevation = elevation;
        this.unsureFrom = unsureFrom;
        this.climbs = find(distance, elevation);
    }

    double length() { return distance.length == 0 ? 0 : distance[distance.length - 1]; }

    /** From points {distance, lat, lon, elevation} in order of distance. */
    static Profile of(List<double[]> points, double unsureFrom) {
        if (points.size() < 2) return new Profile(new double[0], new double[0], unsureFrom);
        double total = points.get(points.size() - 1)[0];
        int n = (int) Math.floor(total / STEP_M) + 1;
        double[] d = new double[n], e = new double[n];
        int j = 0;
        for (int i = 0; i < n; i++) {
            double at = i * STEP_M;
            while (j + 1 < points.size() - 1 && points.get(j + 1)[0] < at) j++;
            double[] a = points.get(j), b = points.get(j + 1);
            double t = b[0] == a[0] ? 0 : Math.max(0, Math.min(1, (at - a[0]) / (b[0] - a[0])));
            d[i] = at;
            e[i] = a[3] + (b[3] - a[3]) * t;
        }
        return new Profile(d, smooth(e), unsureFrom);
    }

    static double[] smooth(double[] e) {
        int half = (int) Math.round(SMOOTH_M / STEP_M / 2);
        double[] out = new double[e.length];
        for (int i = 0; i < e.length; i++) {
            int a = Math.max(0, i - half), b = Math.min(e.length - 1, i + half);
            // Keep the window centred at the ends, so the first and last points don't lean one way.
            int reach = Math.min(i - a, b - i);
            double sum = 0;
            for (int k = i - reach; k <= i + reach; k++) sum += e[k];
            out[i] = sum / (2 * reach + 1);
        }
        return out;
    }

    static List<Climb> find(double[] d, double[] e) {
        List<Climb> out = new ArrayList<>();
        if (d.length < 2) return out;
        int start = 0, top = 0;
        for (int j = 1; j < d.length; j++) {
            if (e[j] > e[top]) {
                top = j;
            } else if (e[top] - e[j] > DROP_M) {
                add(out, d, e, start, top);
                start = top = j;
            } else if (e[j] < e[start] || (top == start && e[j] <= e[start])) {
                start = top = j; // below where it started: the climb hasn't started yet
            }
        }
        add(out, d, e, start, top);
        return out;
    }

    private static void add(List<Climb> out, double[] d, double[] e, int start, int top) {
        int over = Math.max(1, (int) Math.round(STEEP_OVER_M / (d.length > 1 ? d[1] - d[0] : STEP_M)));
        // Leave out a flat lead-in: the climb starts where the road starts rising.
        while (start + over <= top && (e[start + over] - e[start]) / (d[start + over] - d[start]) < LEAD_IN_GRADE) {
            start++;
        }
        double gain = e[top] - e[start], length = d[top] - d[start];
        if (gain < MIN_GAIN_M || length < MIN_LENGTH_M || gain / length < MIN_GRADE) return;
        double steepest = gain / length;
        for (int i = start; i + over <= top; i++) {
            steepest = Math.max(steepest, (e[i + over] - e[i]) / (d[i + over] - d[i]));
        }
        out.add(new Climb(d[start], d[top], gain, steepest));
    }

    /** The climb being ridden or the next one, or null. */
    Climb next() {
        return climbs.isEmpty() ? null : climbs.get(0);
    }

    static boolean onClimb(Climb climb) {
        return climb != null && climb.start <= ON_CLIMB_M;
    }

    /** Elevation at a distance, by straight lines between samples. */
    double elevationAt(double at) {
        if (distance.length == 0) return 0;
        if (at <= 0) return elevation[0];
        int i = (int) Math.floor(at / STEP_M);
        if (i >= distance.length - 1) return elevation[distance.length - 1];
        double t = (at - distance[i]) / STEP_M;
        return elevation[i] + (elevation[i + 1] - elevation[i]) * t;
    }

    /**
     * The part of a course from {@code progress} metres to {@code lookahead} metres further, from its points.
     * Points without elevation are skipped. Null when the course has too few.
     */
    static Profile course(double[] lat, double[] lon, double[] ele, double progress, double lookahead) {
        List<double[]> points = new ArrayList<>();
        double along = 0;
        double[] previous = null;
        for (int i = 0; i < lat.length; i++) {
            if (previous != null) along += Geo.distance(previous[0], previous[1], lat[i], lon[i]);
            previous = new double[] {lat[i], lon[i]};
            if (Double.isNaN(ele[i]) || along < progress - STEP_M) continue;
            if (along > progress + lookahead) break;
            points.add(new double[] {Math.max(0, along - progress), lat[i], lon[i], ele[i]});
        }
        if (points.size() < 2) return null;
        return of(points, Double.NaN);
    }

    /** A made-up road for previews: a short flat, a 1.6 km climb at about 8%, a dip and a gentler one. */
    static Profile sample() {
        List<double[]> points = new ArrayList<>();
        double[][] shape = {{0, 400}, {600, 402}, {1400, 470}, {2200, 532}, {2600, 520}, {3100, 505},
                {4200, 560}, {5000, 575}};
        for (double[] s : shape) points.add(new double[] {s[0], 0, 0, s[1]});
        return of(points, 3_300);
    }
}
