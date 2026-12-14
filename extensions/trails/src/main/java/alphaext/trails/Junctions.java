package alphaext.trails;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the next junction along the trail being ridden and the ways out of it, like a trail sign: for each branch
 * its turn, name, grade and whether it's one-way against you.
 */
final class Junctions {
    /** Look this far ahead along the trail. */
    static final double LOOKAHEAD_M = 150;
    /** Another trail this close to the path ahead joins it. */
    static final double JOIN_M = 8;
    /** A branch's direction is taken from the junction to this far along it. */
    static final double ARM_M = 25;
    /** A branch shorter than this is a stub or a drawing glitch, not a way out. */
    static final double MIN_ARM_M = 12;
    /** Arms closer than this in direction are one way out (the same path in two data sources, say). */
    static final double SAME_DIRECTION_DEGREES = 20;
    private static final double STEP_M = 4;

    static final class Branch {
        final Trail trail;
        /** Degrees from straight on: negative left, positive right. */
        final double turn;
        /** 1 along the way's drawing direction, -1 against. */
        final int direction;
        /** The trail being ridden carries on this way. */
        final boolean continuing;

        Branch(Trail trail, double turn, int direction, boolean continuing) {
            this.trail = trail;
            this.turn = turn;
            this.direction = direction;
            this.continuing = continuing;
        }

        /** One-way, and this branch goes against it. */
        boolean noEntry() { return trail.oneway != 0 && direction != trail.oneway; }

        boolean oneWayAlong() { return trail.oneway != 0 && direction == trail.oneway; }

        String arrow() { return Junctions.arrow(turn); }

        /** The turn in words. */
        String words() { return Junctions.words(turn); }

        /**
         * For alerts: "← 🔴 Rollercoaster", "→ ⚫ Exit ⛔". Only ←, ↑ and → there: the bike computer draws the diagonal
         * arrows as colour emoji.
         */
        String alertText() {
            return alertArrow() + " " + alertName();
        }

        /** "🔴 Rollercoaster", "⚫ Exit ⛔". */
        String alertName() {
            String dot = trail.dot();
            return (dot.isEmpty() ? "" : dot + " ") + trail.displayName() + (noEntry() ? " ⛔" : "");
        }

        String alertArrow() {
            return Math.abs(turn) < 25 ? "↑" : turn < 0 ? "←" : "→";
        }

        /** For the alert: "Bear left: Ridge Line (S3)", "Right: Unnamed track", "Bear right: Loop (S2, no entry)". */
        String describe() {
            StringBuilder s = new StringBuilder(words()).append(": ").append(trail.displayName());
            List<String> notes = new ArrayList<>();
            if (trail.graded()) notes.add(trail.label());
            if (noEntry()) notes.add("no entry");
            if (!notes.isEmpty()) s.append(" (").append(String.join(", ", notes)).append(')');
            return s.toString();
        }
    }

    static final class Junction {
        /** Meters along the trail from the rider. */
        final double distanceMeters;
        final double lat, lon;
        /** Left to right. */
        final List<Branch> branches;

        Junction(double distanceMeters, double lat, double lon, List<Branch> branches) {
            this.distanceMeters = distanceMeters;
            this.lat = lat;
            this.lon = lon;
            this.branches = branches;
        }

        /** Identifies the junction across fixes, to alert once per junction. */
        String key() {
            return String.format(Locale.ROOT, "%.4f,%.4f", lat, lon);
        }

        /** Something other than carrying on along an unnamed, ungraded path. */
        boolean worthTelling() {
            for (Branch b : branches) {
                if (!b.continuing && (b.trail.name != null || b.trail.graded())) return true;
            }
            return false;
        }
    }

    private Junctions() {}

    /** A turn in words, with the same bands as the arrows. */
    static String words(double turn) {
        double a = Math.abs(turn);
        String side = turn < 0 ? "left" : "right";
        if (a < 25) return "Straight on";
        if (a < 70) return "Bear " + side;
        if (a < 135) return turn < 0 ? "Left" : "Right";
        return "Sharp " + side;
    }

    /** Arrows for a turn in degrees: straight within 25°, then half and full turns, then sharp back. */
    static String arrow(double turn) {
        double a = Math.abs(turn);
        if (a < 25) return "↑";
        if (a < 70) return turn < 0 ? "↖" : "↗";
        if (a < 135) return turn < 0 ? "←" : "→";
        return turn < 0 ? "↙" : "↘";
    }

    /**
     * The next junction with a choice of at least two ways out within LOOKAHEAD_M, or null. Needs the rider on a
     * trail with a known direction.
     */
    static Junction ahead(Collection<Trail> trails, Matcher.Match match, double lat, double lon) {
        if (match == null || !match.onTrail || match.direction == 0) return null;
        List<Trail> nearby = new ArrayList<>();
        double reach = LOOKAHEAD_M + ARM_M + JOIN_M;
        for (Trail t : trails) if (MapLines.boxDistance(t, lat, lon) <= reach) nearby.add(t);

        Path path = Path.along(nearby, match.trail, match.direction, lat, lon, LOOKAHEAD_M + JOIN_M);
        Set<String> done = new HashSet<>();
        for (double d = 0; d <= Math.min(LOOKAHEAD_M, path.length); d += STEP_M) {
            double[] p = path.at(d);
            for (Trail t : nearby) {
                if (path.keys.contains(t.key) || done.contains(t.key)) continue;
                if (distance(t, p[0], p[1]) > JOIN_M) continue;
                // The closest point of the path to this trail, a few steps on, is the junction itself.
                double bestD = d, best = Double.MAX_VALUE;
                for (double e = d; e <= Math.min(Math.min(d + 4 * JOIN_M, LOOKAHEAD_M), path.length); e += 1) {
                    double[] q = path.at(e);
                    double dist = distance(t, q[0], q[1]);
                    if (dist < best) {
                        best = dist;
                        bestD = e;
                    }
                }
                double[] j = path.at(bestD);
                if (runsAlong(t, j[0], j[1], path, bestD)) {
                    done.add(t.key);
                    continue;
                }
                Junction junction = at(nearby, path, bestD, j[0], j[1]);
                for (Trail other : nearby) if (distance(other, j[0], j[1]) <= JOIN_M) done.add(other.key);
                if (junction != null) return junction;
            }
        }
        return null;
    }

    /** The ways out of a junction at distance d along the path, or null if there's no real choice there. */
    private static Junction at(List<Trail> nearby, Path path, double d, double jLat, double jLon) {
        double[] before = path.at(Math.max(0, d - 10));
        double[] after = path.at(Math.min(path.length, d + 10));
        double arrival = Geo.bearing(before[0], before[1], jLat, jLon);
        if (d < 1) arrival = Geo.bearing(jLat, jLon, after[0], after[1]);
        double back = arrival + 180;
        List<Branch> branches = new ArrayList<>();
        for (Trail t : nearby) {
            if (distance(t, jLat, jLon) > JOIN_M) continue;
            for (int direction : new int[] {1, -1}) {
                double[] end = walk(t, jLat, jLon, direction, ARM_M);
                if (end == null || Geo.distance(jLat, jLon, end[0], end[1]) < MIN_ARM_M) continue;
                double bearing = Geo.bearing(jLat, jLon, end[0], end[1]);
                if (Geo.angle(bearing, back) < 30) continue;
                double turn = ((bearing - arrival) % 360 + 540) % 360 - 180;
                boolean same = path.keys.contains(t.key)
                        || (t.name != null && path.first != null && t.name.equals(path.first.name));
                boolean continuing = same && Math.abs(turn) < 90;
                branches.add(new Branch(t, turn, direction, continuing));
            }
        }
        // Trail files often cut one trail into many pieces: of the arms named like the trail being ridden, keep only
        // the one that carries straight on.
        Branch straight = null;
        String riddenName = path.first == null ? null : path.first.name;
        for (Branch b : branches) {
            if (riddenName != null && riddenName.equals(b.trail.name) && Math.abs(b.turn) < 90
                    && (straight == null || Math.abs(b.turn) < Math.abs(straight.turn))) {
                straight = b;
            }
        }
        if (riddenName != null) {
            List<Branch> others = new ArrayList<>();
            for (Branch b : branches) {
                if (riddenName.equals(b.trail.name) && b != straight) continue;
                others.add(b);
            }
            branches = others;
        }
        // One branch per direction: keep the trail being ridden, then graded, then named ones.
        branches.sort((a, b) -> Integer.compare(rank(b), rank(a)));
        List<Branch> kept = new ArrayList<>();
        outer:
        for (Branch b : branches) {
            for (Branch k : kept) {
                if (Math.abs(k.turn - b.turn) < SAME_DIRECTION_DEGREES) continue outer;
            }
            kept.add(b);
        }
        if (kept.size() < 2) return null;
        kept.sort((a, b) -> Double.compare(a.turn, b.turn));
        return new Junction(d, jLat, jLon, kept);
    }

    private static int rank(Branch b) {
        return (b.continuing ? 4 : 0) + (b.trail.graded() ? 2 : 0) + (b.trail.name != null ? 1 : 0);
    }

    /**
     * The same path again (both data sources have it, or a road beside the trail): it runs alongside the path both
     * ways rather than branching off. A branch leaving at a very narrow angle counts as alongside too.
     */
    private static boolean runsAlong(Trail t, double lat, double lon, Path path, double d) {
        double[] behind = path.at(Math.max(0, d - 10));
        double[] ahead = path.at(Math.min(path.length, d + 10));
        double forward = Geo.distance(behind[0], behind[1], lat, lon) >= 3
                ? Geo.bearing(behind[0], behind[1], lat, lon) : Geo.bearing(lat, lon, ahead[0], ahead[1]);
        int along = 0;
        boolean any = false;
        for (int direction : new int[] {1, -1}) {
            double[] end = walk(t, lat, lon, direction, ARM_M);
            if (end == null || Geo.distance(lat, lon, end[0], end[1]) < MIN_ARM_M) {
                along++;  // ends here: no branch that way
                continue;
            }
            any = true;
            double bearing = Geo.bearing(lat, lon, end[0], end[1]);
            if (Geo.angle(bearing, forward) < SAME_DIRECTION_DEGREES
                    || Geo.angle(bearing, forward + 180) < SAME_DIRECTION_DEGREES) {
                along++;
            }
        }
        return any && along == 2;
    }

    /** Meters from a point to the nearest part of a trail. */
    static double distance(Trail t, double lat, double lon) {
        double best = Double.MAX_VALUE;
        for (int i = 1; i < t.lat.length; i++) {
            best = Math.min(best, Geo.toSegment(lat, lon, t.lat[i - 1], t.lon[i - 1], t.lat[i], t.lon[i]));
        }
        return best;
    }

    /**
     * From the point of the trail nearest (lat, lon), goes meters along it in a direction (1 with the drawing, -1
     * against) and returns where it gets to, stopping early at the trail's end.
     */
    static double[] walk(Trail t, double lat, double lon, int direction, double meters) {
        int n = t.lat.length;
        if (n < 2) return null;
        int seg = 1;
        double best = Double.MAX_VALUE;
        for (int i = 1; i < n; i++) {
            double d = Geo.toSegment(lat, lon, t.lat[i - 1], t.lon[i - 1], t.lat[i], t.lon[i]);
            if (d < best) {
                best = d;
                seg = i;
            }
        }
        double[] start = project(lat, lon, t.lat[seg - 1], t.lon[seg - 1], t.lat[seg], t.lon[seg]);
        double cLat = start[0], cLon = start[1], left = meters;
        int next = direction > 0 ? seg : seg - 1;
        while (next >= 0 && next < n) {
            double step = Geo.distance(cLat, cLon, t.lat[next], t.lon[next]);
            if (step >= left) {
                double f = left / step;
                return new double[] {cLat + (t.lat[next] - cLat) * f, cLon + (t.lon[next] - cLon) * f};
            }
            left -= step;
            cLat = t.lat[next];
            cLon = t.lon[next];
            next += direction > 0 ? 1 : -1;
        }
        return new double[] {cLat, cLon};
    }

    /** The point of the segment nearest (lat, lon). */
    static double[] project(double lat, double lon, double lat1, double lon1, double lat2, double lon2) {
        double kx = Geo.metersPerDegreeLon(lat);
        double ax = (lon1 - lon) * kx, ay = (lat1 - lat) * Geo.METERS_PER_DEGREE_LAT;
        double dx = (lon2 - lon1) * kx, dy = (lat2 - lat1) * Geo.METERS_PER_DEGREE_LAT;
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / length));
        return new double[] {lat1 + (lat2 - lat1) * t, lon1 + (lon2 - lon1) * t};
    }

    /**
     * The way ahead of the rider as one line: the trail being ridden from the rider on, carried on through pieces of
     * the same way (cut at tile edges) and through a single way that continues where it ends.
     */
    static final class Path {
        final List<double[]> points = new ArrayList<>();
        final List<Double> at = new ArrayList<>();
        final Set<String> keys = new HashSet<>();
        /** The trail being ridden. */
        Trail first;
        double length;

        static Path along(List<Trail> nearby, Trail trail, int direction, double lat, double lon, double meters) {
            Path path = new Path();
            path.first = trail;
            path.add(lat, lon);
            Trail current = trail;
            int dir = direction;
            double[] from = {lat, lon};
            while (current != null && path.length < meters) {
                path.keys.add(current.key);
                path.follow(current, dir, from[0], from[1]);
                double[] end = path.points.get(path.points.size() - 1);
                from = end;
                // Carry on: the same way in the next tile, else the only way that starts or ends here.
                Trail next = null;
                int nextDir = 0, candidates = 0;
                for (Trail t : nearby) {
                    if (path.keys.contains(t.key)) continue;
                    int n = t.lat.length;
                    double toStart = Geo.distance(end[0], end[1], t.lat[0], t.lon[0]);
                    double toEnd = Geo.distance(end[0], end[1], t.lat[n - 1], t.lon[n - 1]);
                    double d = Math.min(toStart, toEnd);
                    if (d > 2 && (t.id != current.id || d > JOIN_M)) {
                        if (distance(t, end[0], end[1]) <= JOIN_M) candidates += 2;  // passes through: a choice
                        continue;
                    }
                    if (t.id == current.id) {
                        next = t;
                        nextDir = toStart <= toEnd ? 1 : -1;
                        candidates = 1;
                        break;
                    }
                    candidates++;
                    next = t;
                    nextDir = toStart <= toEnd ? 1 : -1;
                }
                if (candidates != 1) break;
                current = next;
                dir = nextDir;
            }
            return path;
        }

        private void follow(Trail t, int direction, double lat, double lon) {
            int n = t.lat.length;
            int seg = 1;
            double best = Double.MAX_VALUE;
            for (int i = 1; i < n; i++) {
                double d = Geo.toSegment(lat, lon, t.lat[i - 1], t.lon[i - 1], t.lat[i], t.lon[i]);
                if (d < best) {
                    best = d;
                    seg = i;
                }
            }
            if (direction > 0) {
                for (int i = seg; i < n; i++) add(t.lat[i], t.lon[i]);
            } else {
                for (int i = seg - 1; i >= 0; i--) add(t.lat[i], t.lon[i]);
            }
        }

        private void add(double lat, double lon) {
            if (!points.isEmpty()) {
                double[] last = points.get(points.size() - 1);
                double step = Geo.distance(last[0], last[1], lat, lon);
                if (step < 0.01) return;
                length += step;
            }
            points.add(new double[] {lat, lon});
            at.add(length);
        }

        /** The point d meters along. */
        double[] at(double d) {
            if (points.size() == 1 || d <= 0) return points.get(0);
            for (int i = 1; i < points.size(); i++) {
                if (at.get(i) >= d) {
                    double[] a = points.get(i - 1), b = points.get(i);
                    double span = at.get(i) - at.get(i - 1);
                    double f = span == 0 ? 0 : (d - at.get(i - 1)) / span;
                    return new double[] {a[0] + (b[0] - a[0]) * f, a[1] + (b[1] - a[1]) * f};
                }
            }
            return points.get(points.size() - 1);
        }
    }
}
