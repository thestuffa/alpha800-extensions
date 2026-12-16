package alphaext.safety;

/**
 * Tells a crash from a hard landing: a hard impact, or the bike tipping onto its side, while riding, followed by
 * the bike staying stopped. Then a countdown the rider can stop by riding on, pausing the ride, or pressing
 * "I'm OK"; when it runs out, the contact gets the alert.
 *
 * <p>Times are milliseconds on one monotonic clock, accelerations m/s² (gravity included), speeds m/s.
 * Thread-safe: the accelerometer and the host call it from different threads.
 */
final class CrashDetector {
    enum Sensitivity {
        LOW(7.0), MEDIUM(5.0), HIGH(3.5);

        /** The impact that starts the check, in g. */
        final double impactG;

        Sensitivity(double impactG) { this.impactG = impactG; }
    }

    enum State { WATCHING, IMPACT, COUNTDOWN, SENT }

    enum Event { COUNTDOWN, SEND, CANCELLED, CANCELLED_AFTER_SENDING }

    static final double MOVING_MPS = 2.5;
    static final double STOPPED_MPS = 1.0;
    /** An impact counts only this soon after riding. */
    static final long RECENT_MOVE_MS = 5_000;
    /** After the impact, the bike has to stop within this. */
    static final long STOP_WITHIN_MS = 15_000;
    /** And stay stopped this long before the countdown. */
    static final long STILL_MS = 15_000;
    static final long COUNTDOWN_MS = 60_000;
    /** Riding this long cancels. */
    static final long RIDE_ON_MS = 5_000;
    static final double TIP_DEGREES = 55;
    static final long TIP_MS = 5_000;
    /** A tip-over counts this soon after riding. */
    static final long TIP_AFTER_MOVE_MS = 20_000;
    private static final double G = 9.80665;
    private static final double FAST_TAU_MS = 300;
    private static final double SLOW_TAU_MS = 20_000;

    private Sensitivity sensitivity;
    private State state = State.WATCHING;
    private long impactAt;
    private double impactG;
    private boolean tipped;
    private long countdownAt;
    private long sentAt;
    private double speed = Double.NaN;
    private long lastMovingAt = Long.MIN_VALUE / 2;
    private long fastSince = -1;
    private long stoppedSince = -1;
    private long tippedSince = -1;
    private long lastAccelAt = -1;
    private double[] fast;
    private double[] upright;

    CrashDetector(Sensitivity sensitivity) {
        this.sensitivity = sensitivity;
    }

    synchronized void setSensitivity(Sensitivity sensitivity) { this.sensitivity = sensitivity; }

    synchronized State state() { return state; }

    /** Strongest impact of the current alert, in g; 0 for a tip-over. */
    synchronized double impactG() { return impactG; }

    synchronized boolean tipped() { return tipped; }

    synchronized long countdownLeft(long now) {
        return state == State.COUNTDOWN ? Math.max(0, countdownAt + COUNTDOWN_MS - now) : 0;
    }

    synchronized Event accel(long now, double x, double y, double z) {
        double dt = lastAccelAt < 0 ? 0 : Math.min(1_000, now - lastAccelAt);
        lastAccelAt = now;
        if (fast == null) {
            fast = new double[] {x, y, z};
        } else {
            lowPass(fast, x, y, z, dt, FAST_TAU_MS);
        }
        double g = Math.sqrt(x * x + y * y + z * z) / G;
        boolean movedRecently = now - lastMovingAt <= RECENT_MOVE_MS;
        if (state == State.WATCHING) {
            if (moving() && fastSince >= 0) {
                // How the computer sits on the bike while riding: the slow average of gravity.
                if (upright == null) upright = fast.clone();
                else lowPass(upright, fast[0], fast[1], fast[2], dt, SLOW_TAU_MS);
            }
            if (movedRecently && g >= sensitivity.impactG) {
                state = State.IMPACT;
                impactAt = now;
                impactG = g;
                tipped = false;
                return null;
            }
            if (upright != null && angle(fast, upright) > TIP_DEGREES) {
                if (tippedSince < 0) tippedSince = now;
            } else {
                tippedSince = -1;
            }
        } else if (state == State.IMPACT && now - impactAt < 1_000) {
            impactG = Math.max(impactG, g);
        }
        return tick(now);
    }

    synchronized Event speed(long now, double metersPerSecond) {
        speed = metersPerSecond;
        if (metersPerSecond >= MOVING_MPS) {
            lastMovingAt = now;
            if (fastSince < 0) fastSince = now;
        } else {
            fastSince = -1;
        }
        if (metersPerSecond < STOPPED_MPS) {
            if (stoppedSince < 0) stoppedSince = now;
        } else {
            stoppedSince = -1;
        }
        return tick(now);
    }

    synchronized Event tick(long now) {
        switch (state) {
            case WATCHING:
                if (tippedSince >= 0 && now - tippedSince >= TIP_MS && stoppedSince >= 0
                        && now - lastMovingAt <= TIP_AFTER_MOVE_MS) {
                    state = State.IMPACT;
                    impactAt = now;
                    impactG = 0;
                    tipped = true;
                }
                return null;
            case IMPACT:
                if (ridingOn(now, impactAt)) {
                    state = State.WATCHING;
                    return null;
                }
                if (stoppedSince >= 0) {
                    if (now - Math.max(stoppedSince, impactAt) >= STILL_MS) {
                        state = State.COUNTDOWN;
                        countdownAt = now;
                        return Event.COUNTDOWN;
                    }
                } else if (now - impactAt > STOP_WITHIN_MS) {
                    state = State.WATCHING;
                }
                return null;
            case COUNTDOWN:
                if (ridingOn(now, countdownAt)) return reset();
                if (now - countdownAt >= COUNTDOWN_MS) {
                    state = State.SENT;
                    sentAt = now;
                    return Event.SEND;
                }
                return null;
            case SENT:
                return ridingOn(now, sentAt) ? reset() : null;
            default:
                return null;
        }
    }

    /** "I'm OK", or the rider paused or ended the ride. */
    synchronized Event cancel() {
        if (state == State.COUNTDOWN || state == State.SENT) return reset();
        state = State.WATCHING;
        return null;
    }

    private Event reset() {
        Event event = state == State.SENT ? Event.CANCELLED_AFTER_SENDING : Event.CANCELLED;
        state = State.WATCHING;
        tippedSince = -1;
        return event;
    }

    /** Riding again for {@link #RIDE_ON_MS}, counted from {@code since} at the earliest. */
    private boolean ridingOn(long now, long since) {
        return fastSince >= 0 && now - Math.max(fastSince, since) >= RIDE_ON_MS;
    }

    private boolean moving() {
        return !Double.isNaN(speed) && speed >= MOVING_MPS;
    }

    private static void lowPass(double[] v, double x, double y, double z, double dt, double tau) {
        double a = dt / (tau + dt);
        v[0] += a * (x - v[0]);
        v[1] += a * (y - v[1]);
        v[2] += a * (z - v[2]);
    }

    /** Degrees between two vectors. */
    static double angle(double[] a, double[] b) {
        double dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2];
        double la = Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
        double lb = Math.sqrt(b[0] * b[0] + b[1] * b[1] + b[2] * b[2]);
        if (la == 0 || lb == 0) return 0;
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, dot / (la * lb)))));
    }
}
