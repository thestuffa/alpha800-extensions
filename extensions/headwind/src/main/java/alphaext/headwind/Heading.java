package alphaext.headwind;

import android.location.Location;

import com.xcadey.sdk.MapCoordinate;
import com.xcadey.sdk.RidingLocation;

/**
 * The rider's direction of travel. Uses the host's GPS course while moving and otherwise the bearing between
 * fixes at least 15 m apart. Keeps the last reliable value while stopped.
 */
final class Heading {
    private static final double MOVING_MPS = 1.5;
    private static final float MIN_STEP_M = 15;
    private static final long STALE_MS = 5 * 60_000;

    private static volatile Double degrees;
    private static volatile long updatedAtMillis;
    private static MapCoordinate anchor;

    private Heading() {}

    /** Null when no recent heading is known. */
    static Double degrees() {
        return System.currentTimeMillis() - updatedAtMillis > STALE_MS ? null : degrees;
    }

    /** Main thread. */
    static void update(RidingLocation location) {
        if (location == null) return;
        MapCoordinate here = location.coordinate();
        Double course = location.headingDegrees();
        Double speed = location.gpsSpeedMetersPerSecond();
        if (course != null && (speed == null || speed >= MOVING_MPS)) {
            set(course);
            anchor = here;
            return;
        }
        if (anchor == null) {
            anchor = here;
            return;
        }
        float[] result = new float[2];
        Location.distanceBetween(anchor.latitude(), anchor.longitude(), here.latitude(), here.longitude(), result);
        if (result[0] >= MIN_STEP_M) {
            set(result[1]);
            anchor = here;
        }
    }

    private static void set(double value) {
        degrees = ((value % 360) + 360) % 360;
        updatedAtMillis = System.currentTimeMillis();
    }
}
