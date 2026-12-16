package alphaext.safety;

/**
 * Bike alarm: once armed and settled, moving or tilting the bike triggers it. Times in ms, accelerations m/s².
 * Thread-safe.
 */
final class MotionAlarm {
    /** Time to settle after arming, so arming with a button press doesn't trigger it. */
    static final long SETTLE_MS = 3_000;
    /** A shake: this many samples off by more than {@link #SHAKE_MS2} within {@link #WINDOW_MS}. */
    static final int SHAKES = 5;
    static final double SHAKE_MS2 = 2.5;
    static final long WINDOW_MS = 1_000;
    /** Or turned by this much from where it was armed. */
    static final double TILT_DEGREES = 12;
    /** At most one trigger per this. */
    static final long REPEAT_MS = 60_000;

    private boolean armed;
    private long armedAt;
    private double[] rest;
    private double[] smooth;
    private final long[] shakes = new long[SHAKES];
    private int shakeCount;
    private long triggeredAt = Long.MIN_VALUE / 2;
    private long lastAt = -1;

    synchronized boolean armed() { return armed; }

    synchronized void arm(long now) {
        armed = true;
        armedAt = now;
        rest = null;
        smooth = null;
        shakeCount = 0;
        triggeredAt = Long.MIN_VALUE / 2;
    }

    synchronized void disarm() {
        armed = false;
    }

    /** True when this sample triggers the alarm. */
    synchronized boolean accel(long now, double x, double y, double z) {
        double dt = lastAt < 0 ? 0 : Math.min(1_000, now - lastAt);
        lastAt = now;
        if (!armed) return false;
        if (smooth == null) smooth = new double[] {x, y, z};
        double a = dt / (200 + dt);
        smooth[0] += a * (x - smooth[0]);
        smooth[1] += a * (y - smooth[1]);
        smooth[2] += a * (z - smooth[2]);
        if (now - armedAt < SETTLE_MS) {
            rest = smooth.clone();
            return false;
        }
        if (rest == null) rest = smooth.clone();
        double dx = x - rest[0], dy = y - rest[1], dz = z - rest[2];
        boolean shake = Math.sqrt(dx * dx + dy * dy + dz * dz) > SHAKE_MS2;
        if (shake) {
            shakes[shakeCount % SHAKES] = now;
            shakeCount++;
        }
        boolean shaken = shakeCount >= SHAKES && now - shakes[(shakeCount - SHAKES) % SHAKES] <= WINDOW_MS;
        boolean turned = CrashDetector.angle(smooth, rest) > TILT_DEGREES;
        if ((shaken || turned) && now - triggeredAt >= REPEAT_MS) {
            triggeredAt = now;
            shakeCount = 0;
            return true;
        }
        return false;
    }
}
