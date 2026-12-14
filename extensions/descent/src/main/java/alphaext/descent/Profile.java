package alphaext.descent;

import android.location.Location;

import com.xcadey.sdk.MapCoordinate;
import com.xcadey.sdk.RideNavigation;
import com.xcadey.sdk.RideRoute;
import com.xcadey.sdk.RidingLocation;

import java.util.ArrayList;
import java.util.List;

/** A route as distance and elevation arrays, with the rider's position along it. */
final class Profile {
    /** Farther than this from the route, a GPS position is not projected onto it. */
    private static final float MAX_OFF_ROUTE_M = 200;
    /** A descent counts once it has dropped this much. */
    static final double MIN_DESCENT_DROP_M = 30;
    /** A rise of more than this ends a descent. */
    private static final double DESCENT_END_RISE_M = 10;
    /** A change of direction of at least this much within about 40 m is a tight turn. */
    private static final double TIGHT_TURN_DEGREES = 90;

    /** One continuous descent between two distances along the route. */
    static final class Descent {
        final double start;
        final double end;
        final double drop;

        Descent(double start, double end, double drop) {
            this.start = start;
            this.end = end;
            this.drop = drop;
        }
    }

    final RideRoute route;
    final double[] latitude;
    final double[] longitude;
    final double[] distance;
    /** Null when the route has no usable elevation. */
    final double[] elevation;
    final double total;
    private int lastIndex;

    private Profile(RideRoute route, double[] latitude, double[] longitude, double[] distance, double[] elevation) {
        this.route = route;
        this.latitude = latitude;
        this.longitude = longitude;
        this.distance = distance;
        this.elevation = elevation;
        this.total = distance.length == 0 ? 0 : distance[distance.length - 1];
    }

    /** A made-up 30 km route with two climbs, for previews. */
    static Profile sample() {
        int n = 301;
        double[] lat = new double[n], lon = new double[n], dist = new double[n], ele = new double[n];
        for (int i = 0; i < n; i++) {
            dist[i] = i * 100;
            double km = i / 10.0;
            ele[i] = 120 + 260 * Math.exp(-Math.pow((km - 9) / 3.2, 2)) + 140 * Math.exp(-Math.pow((km - 22) / 2, 2))
                    + 15 * Math.sin(km * 1.7);
        }
        return new Profile(null, lat, lon, dist, ele);
    }

    /** A profile from raw arrays, for tests. */
    static Profile of(double[] latitude, double[] longitude, double[] distance, double[] elevation) {
        return new Profile(null, latitude, longitude, distance, elevation);
    }

    /** Null for a route without geometry. */
    static Profile of(RideRoute route) {
        if (route == null) return null;
        List<RideRoute.RoutePoint> points = new ArrayList<>();
        for (List<RideRoute.RoutePoint> segment : route.segments()) points.addAll(segment);
        if (points.size() < 2) return null;
        int n = points.size();
        double[] lat = new double[n], lon = new double[n], dist = new double[n], ele = new double[n];
        boolean[] known = new boolean[n];
        int knownCount = 0;
        float[] step = new float[1];
        for (int i = 0; i < n; i++) {
            RideRoute.RoutePoint point = points.get(i);
            lat[i] = point.coordinate().latitude();
            lon[i] = point.coordinate().longitude();
            if (i > 0) {
                Location.distanceBetween(lat[i - 1], lon[i - 1], lat[i], lon[i], step);
                dist[i] = dist[i - 1] + step[0];
            }
            Double e = point.elevationMeters();
            if (e != null) {
                ele[i] = e;
                known[i] = true;
                knownCount++;
            }
        }
        return new Profile(route, lat, lon, dist, knownCount >= 2 ? smooth(fill(ele, known, dist), dist, 75) : null);
    }

    /**
     * Averages each elevation with its neighbours within a distance, weighted by the spacing, so the steps in
     * simplified route geometry do not show up as alternating steep and descending grades.
     */
    static double[] smooth(double[] ele, double[] dist, double radius) {
        int n = ele.length;
        double[] out = new double[n];
        int lo = 0, hi = 0;
        for (int i = 0; i < n; i++) {
            while (dist[i] - dist[lo] > radius) lo++;
            while (hi + 1 < n && dist[hi + 1] - dist[i] <= radius) hi++;
            double sum = 0, weight = 0;
            for (int j = lo; j <= hi; j++) {
                double w = 1 + radius - Math.abs(dist[j] - dist[i]);
                sum += ele[j] * w;
                weight += w;
            }
            out[i] = sum / weight;
        }
        return out;
    }

    /** Interpolates missing elevations along the distance and holds the ends. */
    private static double[] fill(double[] ele, boolean[] known, double[] dist) {
        int n = ele.length;
        int previous = -1;
        for (int i = 0; i < n; i++) {
            if (!known[i]) continue;
            if (previous < 0) {
                for (int j = 0; j < i; j++) ele[j] = ele[i];
            } else {
                for (int j = previous + 1; j < i; j++) {
                    double span = dist[i] - dist[previous];
                    double t = span <= 0 ? 0 : (dist[j] - dist[previous]) / span;
                    ele[j] = ele[previous] + (ele[i] - ele[previous]) * t;
                }
            }
            previous = i;
        }
        for (int j = previous + 1; j < n; j++) ele[j] = ele[previous];
        return ele;
    }

    double elevationAt(double d) {
        if (d <= 0) return elevation[0];
        if (d >= total) return elevation[elevation.length - 1];
        int i = indexAt(d);
        double span = distance[i + 1] - distance[i];
        double t = span <= 0 ? 0 : (d - distance[i]) / span;
        return elevation[i] + (elevation[i + 1] - elevation[i]) * t;
    }

    /** The last point at or before the distance. */
    private int indexAt(double d) {
        int lo = 0, hi = distance.length - 1;
        while (lo < hi - 1) {
            int mid = (lo + hi) >>> 1;
            if (distance[mid] <= d) lo = mid; else hi = mid;
        }
        return lo;
    }

    /** Climbing between two distances, sampled every 25 m with a 2 m dead band against GPS-like noise. */
    double ascent(double from, double to) {
        if (elevation == null || to <= from) return 0;
        double sum = 0;
        double reference = elevationAt(from);
        for (double d = from + 25; d <= to + 24.9; d += 25) {
            double e = elevationAt(Math.min(d, to));
            if (e - reference >= 2) {
                sum += e - reference;
                reference = e;
            } else if (e < reference) {
                reference = e;
            }
        }
        return sum;
    }

    /** Grade in percent around a distance, measured over the given window. */
    double grade(double d, double window) {
        double half = Math.max(window, 50) / 2;
        double a = Math.max(0, d - half), b = Math.min(total, d + half);
        if (b - a < 1) return 0;
        return (elevationAt(b) - elevationAt(a)) / (b - a) * 100;
    }

    /**
     * The next descent that starts within the horizon from a distance, or the rest of the one under way there. The
     * descent runs from its highest point until the route rises again by more than 10 m; drops under 30 m are
     * skipped.
     */
    Descent nextDescent(double from, double horizon) {
        if (elevation == null) return null;
        double peakAt = from, peak = elevationAt(from), lowAt = from, low = peak;
        boolean down = false;
        for (double d = from + 10; d < total + 10; d += 10) {
            double at = Math.min(d, total);
            double e = elevationAt(at);
            if (!down) {
                if (at - from > horizon) break;
                if (e >= peak) {
                    peak = e;
                    peakAt = at;
                } else if (peak - e >= DESCENT_END_RISE_M) {
                    down = true;
                    low = e;
                    lowAt = at;
                }
            } else if (e <= low) {
                low = e;
                lowAt = at;
            } else if (e - low > DESCENT_END_RISE_M) {
                if (peak - low >= MIN_DESCENT_DROP_M) return new Descent(peakAt, lowAt, peak - low);
                down = false;
                peak = e;
                peakAt = at;
            }
            if (at >= total) break;
        }
        return down && peak - low >= MIN_DESCENT_DROP_M ? new Descent(peakAt, lowAt, peak - low) : null;
    }

    /** The steepest downhill grade between two distances, as a positive percentage over 100 m. */
    double steepestDescent(double from, double to) {
        double steepest = 0;
        for (double d = from + 50; d <= to - 50 + 1e-6; d += 25) steepest = Math.max(steepest, -grade(d, 100));
        return steepest;
    }

    /** Where the route turns by 90 degrees or more within about 40 m, such as switchbacks. */
    List<Double> tightTurns(double from, double to) {
        List<Double> turns = new ArrayList<>();
        for (double d = Math.max(from, 20); d <= Math.min(to, total - 20); d += 5) {
            if (!turns.isEmpty() && d - turns.get(turns.size() - 1) < 40) continue;
            double before = bearing(pointAt(d - 20), pointAt(d));
            double after = bearing(pointAt(d), pointAt(d + 20));
            double turn = Math.abs(((after - before) % 360 + 540) % 360 - 180);
            if (turn >= TIGHT_TURN_DEGREES) turns.add(d);
        }
        return turns;
    }

    /** Latitude and longitude at a distance along the route. */
    double[] pointAt(double d) {
        int n = distance.length;
        if (d <= 0) return new double[] {latitude[0], longitude[0]};
        if (d >= total) return new double[] {latitude[n - 1], longitude[n - 1]};
        int i = indexAt(d);
        double span = distance[i + 1] - distance[i];
        double t = span <= 0 ? 0 : (d - distance[i]) / span;
        return new double[] {latitude[i] + (latitude[i + 1] - latitude[i]) * t,
                longitude[i] + (longitude[i + 1] - longitude[i]) * t};
    }

    /** Initial bearing in degrees from one point to another, accurate enough over short distances. */
    static double bearing(double[] from, double[] to) {
        double dy = to[0] - from[0];
        double dx = (to[1] - from[1]) * Math.cos(Math.toRadians((from[0] + to[0]) / 2));
        return (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360;
    }

    /** The route point nearest a position, anywhere on the route. */
    int nearestIndex(MapCoordinate here) {
        return nearest(here, 0, distance.length - 1);
    }

    /**
     * Distance covered along this profile. Uses the host's remaining course distance when it has one and otherwise
     * projects the GPS position onto the route, preferring the part near the last match so loops do not jump.
     */
    synchronized Double progress(RideNavigation navigation, RidingLocation location) {
        if (navigation != null && navigation.remainingCourseDistanceMeters() != null) {
            Double routeTotal = route == null ? null : route.distanceMeters();
            double length = routeTotal != null && routeTotal > 0 ? routeTotal : total;
            double done = length - navigation.remainingCourseDistanceMeters();
            return Math.max(0, Math.min(total, done * total / length));
        }
        if (location == null) return null;
        MapCoordinate here = location.coordinate();
        int window = 400;
        int best = nearest(here, Math.max(0, lastIndex - 50), Math.min(distance.length - 1, lastIndex + window));
        if (offBy(here, best) > MAX_OFF_ROUTE_M) best = nearest(here, 0, distance.length - 1);
        if (offBy(here, best) > MAX_OFF_ROUTE_M) return null;
        lastIndex = best;
        return distance[best];
    }

    private int nearest(MapCoordinate here, int from, int to) {
        int best = from;
        double bestScore = Double.MAX_VALUE;
        double cos = Math.cos(Math.toRadians(here.latitude()));
        for (int i = from; i <= to; i++) {
            double dy = latitude[i] - here.latitude();
            double dx = (longitude[i] - here.longitude()) * cos;
            double score = dx * dx + dy * dy;
            if (score < bestScore) {
                bestScore = score;
                best = i;
            }
        }
        return best;
    }

    private float offBy(MapCoordinate here, int index) {
        float[] result = new float[1];
        Location.distanceBetween(here.latitude(), here.longitude(), latitude[index], longitude[index], result);
        return result[0];
    }
}
