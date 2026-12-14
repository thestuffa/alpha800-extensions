package alphaext.trails;

/** Small-distance geometry on a local flat projection, good to a few meters over a few kilometers. */
final class Geo {
    static final double METERS_PER_DEGREE_LAT = 111_195;

    private Geo() {}

    static double metersPerDegreeLon(double lat) {
        return METERS_PER_DEGREE_LAT * Math.cos(Math.toRadians(lat));
    }

    static double distance(double lat1, double lon1, double lat2, double lon2) {
        double dy = (lat2 - lat1) * METERS_PER_DEGREE_LAT;
        double dx = (lon2 - lon1) * metersPerDegreeLon((lat1 + lat2) / 2);
        return Math.hypot(dx, dy);
    }

    /** Clockwise from north, 0–360. */
    static double bearing(double lat1, double lon1, double lat2, double lon2) {
        double dy = (lat2 - lat1) * METERS_PER_DEGREE_LAT;
        double dx = (lon2 - lon1) * metersPerDegreeLon((lat1 + lat2) / 2);
        double degrees = Math.toDegrees(Math.atan2(dx, dy));
        return degrees < 0 ? degrees + 360 : degrees;
    }

    /** The smallest angle between two bearings, 0–180. */
    static double angle(double a, double b) {
        double d = Math.abs(a - b) % 360;
        return d > 180 ? 360 - d : d;
    }

    /**
     * Distance in meters from (lat, lon) to the segment (lat1, lon1)–(lat2, lon2), with x and y in meters around
     * the point.
     */
    static double toSegment(double lat, double lon, double lat1, double lon1, double lat2, double lon2) {
        double kx = metersPerDegreeLon(lat);
        double ax = (lon1 - lon) * kx, ay = (lat1 - lat) * METERS_PER_DEGREE_LAT;
        double bx = (lon2 - lon) * kx, by = (lat2 - lat) * METERS_PER_DEGREE_LAT;
        double dx = bx - ax, dy = by - ay;
        double length = dx * dx + dy * dy;
        double t = length == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / length));
        return Math.hypot(ax + t * dx, ay + t * dy);
    }
}
