package alphaext.trails;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;

/** Chooses which trails to draw on the ride map and cuts them into lines the host accepts. */
final class MapLines {
    /** The host takes 2–256 points per line. */
    static final int MAX_POINTS = 256;

    static final class Line {
        final String id;
        final int color;
        final double[] lat;
        final double[] lon;

        Line(String id, int color, double[] lat, double[] lon) {
            this.id = id;
            this.color = color;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private MapLines() {}

    /**
     * Graded trails within radius meters, nearest first, as at most maxLines lines. Unrated paths are left to the
     * base map. A long way becomes several lines that share their end points.
     */
    static List<Line> around(Collection<Trail> trails, double lat, double lon, double radius, int maxLines) {
        List<Trail> graded = new ArrayList<>();
        for (Trail trail : trails) {
            if (trail.graded() && boxDistance(trail, lat, lon) <= radius) graded.add(trail);
        }
        graded.sort((a, b) -> Double.compare(boxDistance(a, lat, lon), boxDistance(b, lat, lon)));
        List<Line> lines = new ArrayList<>();
        for (Trail trail : graded) {
            int n = trail.lat.length;
            for (int start = 0, part = 0; start < n - 1; start += MAX_POINTS - 1, part++) {
                if (lines.size() >= maxLines) return lines;
                int end = Math.min(n, start + MAX_POINTS);
                lines.add(new Line(trail.key + "_" + part, trail.color(),
                        Arrays.copyOfRange(trail.lat, start, end), Arrays.copyOfRange(trail.lon, start, end)));
            }
        }
        return lines;
    }

    /** Meters from a point to a trail's bounding box; 0 inside it. */
    static double boxDistance(Trail trail, double lat, double lon) {
        double a = Math.max(trail.minLat, Math.min(trail.maxLat, lat));
        double b = Math.max(trail.minLon, Math.min(trail.maxLon, lon));
        return Geo.distance(lat, lon, a, b);
    }
}
