package alphaext.dynamics;

/**
 * Finds jumps in the accelerometer's total acceleration. While the bike is in the air the device is in free fall
 * with it and reads well under 1 g; the landing reads well over 1 g. Short dips (bumps, a rear wheel skipping) and
 * long ones (the bike carried or dropped) are not jumps.
 */
final class JumpDetector {
    /** Below this the bike is unloaded, as in the air. */
    static final double AIR_G = 0.5;
    /** A landing reaches at least this. */
    static final double LANDING_G = 1.6;
    static final long MIN_AIR_NANOS = 200_000_000L;
    static final long MAX_AIR_NANOS = 2_500_000_000L;
    /**
     * A single mild reading (under SPIKE_G, shorter than SPIKE_NANOS) inside an airtime is noise, such as a pedal
     * kick. Anything harder is a touchdown: on rough ground readings alternate between low and high, and at the
     * ALPHA 800's 20 readings a second each one spans a whole bump.
     */
    static final double SPIKE_G = 0.8;
    static final long SPIKE_NANOS = 60_000_000L;
    /** How long after touching down the landing's peak is looked for. */
    static final long LANDING_WINDOW_NANOS = 300_000_000L;
    /** Slower than this it's not riding: walking, carrying the bike, or a rest. */
    static final double MIN_SPEED_MPS = 2.5;

    static final double GRAVITY = 9.80665;

    /** One jump. Distance and height assume a flat landing at the take-off speed. */
    static final class Jump {
        final long takeOffNanos;
        final double airtimeSeconds;
        final double speedMps;
        final double landingG;

        Jump(long takeOffNanos, double airtimeSeconds, double speedMps, double landingG) {
            this.takeOffNanos = takeOffNanos;
            this.airtimeSeconds = airtimeSeconds;
            this.speedMps = speedMps;
            this.landingG = landingG;
        }

        double distanceMeters() {
            return speedMps * airtimeSeconds;
        }

        /** The height of a ballistic arc with this airtime: g·t²/8. */
        double heightMeters() {
            return GRAVITY * airtimeSeconds * airtimeSeconds / 8;
        }
    }

    private enum State { GROUND, AIR, LANDING }

    private State state = State.GROUND;
    private long airStart;
    private long highSince = -1;
    private long touchDown;
    private double peak;
    private double speed;

    void reset() {
        state = State.GROUND;
        highSince = -1;
    }

    /**
     * Feeds one reading: its time, total acceleration in g and the current speed. Returns a jump once its landing
     * has been measured, otherwise null.
     */
    Jump feed(long nanos, double g, double speedMps) {
        switch (state) {
            case GROUND:
                if (g < AIR_G) {
                    state = State.AIR;
                    airStart = nanos;
                    highSince = -1;
                    speed = speedMps;
                }
                return null;
            case AIR:
                if (g < AIR_G) {
                    // A long fall stays one airtime, rejected at its landing, rather than restarting as a jump.
                    highSince = -1;
                    return null;
                }
                if (highSince < 0) highSince = nanos;
                if (g >= SPIKE_G || nanos - highSince >= SPIKE_NANOS) {
                    state = State.LANDING;
                    touchDown = highSince;
                    peak = g;
                }
                return null;
            default:
                peak = Math.max(peak, g);
                if (nanos - touchDown < LANDING_WINDOW_NANOS) return null;
                long start = airStart;
                long air = touchDown - airStart;
                double takeOffSpeed = speed, landing = peak;
                if (g < AIR_G) {
                    state = State.AIR;
                    airStart = nanos;
                    highSince = -1;
                    speed = speedMps;
                } else {
                    state = State.GROUND;
                }
                if (air < MIN_AIR_NANOS || air > MAX_AIR_NANOS || landing < LANDING_G
                        || takeOffSpeed < MIN_SPEED_MPS) {
                    return null;
                }
                return new Jump(start, air / 1e9, takeOffSpeed, landing);
        }
    }
}
