package alphaext.trails;

/** Finds the trail the rider is on, or the nearest one, from a GPS fix and heading. */
final class Matcher {
    /** A GPS fix this close to a trail counts as riding it. */
    static final double ON_TRAIL_M = 20;
    /** Stay on the previous trail up to this far, so a parallel or crossing path doesn't steal the match. */
    static final double KEEP_M = 28;
    /** Look this far for the nearest trail when the rider isn't on one. */
    static final double NEAREST_M = 500;
    /** A segment turned this far from the heading (either way along it) is less likely the one being ridden. */
    private static final double CROSSING_DEGREES = 55;
    private static final double CROSSING_PENALTY_M = 15;

    static final class Match {
        final Trail trail;
        final double distanceMeters;
        final boolean onTrail;
        /** 1 riding along the way's drawing direction, -1 against it, 0 unknown (no heading). */
        final int direction;

        Match(Trail trail, double distanceMeters, boolean onTrail, int direction) {
            this.trail = trail;
            this.distanceMeters = distanceMeters;
            this.onTrail = onTrail;
            this.direction = direction;
        }

        boolean wrongWay() {
            return onTrail && trail.oneway != 0 && direction != 0 && direction != trail.oneway;
        }

        /** Riding a one-way trail the right way. */
        boolean oneWayAlong() {
            return onTrail && trail.oneway != 0 && direction == trail.oneway;
        }
    }

    private Matcher() {}

    /**
     * Matches a position against trails. The heading may be null; previous is the trail matched at the last fix,
     * if any. Returns null when no trail is within NEAREST_M.
     */
    static Match match(Iterable<Trail> trails, double lat, double lon, Double heading, Trail previous) {
        double kLat = 1 / Geo.METERS_PER_DEGREE_LAT;
        double kLon = 1 / Geo.metersPerDegreeLon(lat);
        Trail best = null;
        double bestScore = Double.MAX_VALUE, bestDistance = 0, bestBearing = Double.NaN;
        Trail nearest = null;
        double nearestDistance = NEAREST_M;
        for (Trail trail : trails) {
            // Cheap box test first.
            if (lat < trail.minLat - NEAREST_M * kLat || lat > trail.maxLat + NEAREST_M * kLat
                    || lon < trail.minLon - NEAREST_M * kLon || lon > trail.maxLon + NEAREST_M * kLon) {
                continue;
            }
            for (int i = 1; i < trail.lat.length; i++) {
                double d = Geo.toSegment(lat, lon, trail.lat[i - 1], trail.lon[i - 1], trail.lat[i], trail.lon[i]);
                if (d < nearestDistance) {
                    nearestDistance = d;
                    nearest = trail;
                }
                boolean same = previous != null && trail.id == previous.id;
                if (d > (same ? KEEP_M : ON_TRAIL_M)) continue;
                double bearing = Geo.bearing(trail.lat[i - 1], trail.lon[i - 1], trail.lat[i], trail.lon[i]);
                double score = d;
                if (heading != null) {
                    double off = Math.min(Geo.angle(heading, bearing), Geo.angle(heading, bearing + 180));
                    if (off > CROSSING_DEGREES) score += CROSSING_PENALTY_M;
                }
                if (same) score -= ON_TRAIL_M;
                if (score < bestScore) {
                    bestScore = score;
                    best = trail;
                    bestDistance = d;
                    bestBearing = bearing;
                }
            }
        }
        if (best != null) {
            int direction = 0;
            if (heading != null) direction = Geo.angle(heading, bestBearing) <= 90 ? 1 : -1;
            return new Match(best, bestDistance, true, direction);
        }
        return nearest == null ? null : new Match(nearest, nearestDistance, false, 0);
    }
}
