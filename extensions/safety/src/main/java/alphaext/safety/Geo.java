package alphaext.safety;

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
}
