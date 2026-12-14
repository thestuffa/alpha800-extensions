package alphaext.dynamics;

import java.util.ArrayDeque;
import java.util.Locale;

/**
 * One ride's numbers: jumps, Grit (how hard the ground and gradient were) and Flow (braking on descents, lower is
 * smoother). Fed with accelerometer readings and the ride's speed and gradient; safe to call from any thread.
 */
final class RideDynamics {
    /** Moving slower than this doesn't count toward Grit. */
    static final double MOVING_MPS = 1.5;
    /** Descents for Flow: at least this steep and this fast. */
    static final double DESCENT_GRADE = -3;
    static final double DESCENT_MPS = 2.0;
    /** Deceleration a rider coasting downhill gets anyway from air and rolling resistance, in m/s². */
    static final double COASTING_DECELERATION = 0.3;
    static final int WINDOW_SECONDS = 60;

    private final JumpDetector detector = new JumpDetector();

    // The second being collected, for vibration.
    private long secondStart = -1;
    private int samples;
    private double sum, sumSquares;

    // Latest motion from the bike computer.
    private double speed = Double.NaN, grade = Double.NaN;
    private long speedAtMillis = -1;
    private double previousSpeed = Double.NaN;

    int jumps;
    JumpDetector.Jump lastJump;
    double maxAirtime, maxDistance, maxHeight, maxLandingG;
    double totalAirtime;

    long movingSeconds;
    double gritSum;
    private final ArrayDeque<Double> gritWindow = new ArrayDeque<>();

    long descentSeconds;
    double brakingSum;
    private final ArrayDeque<Double> flowWindow = new ArrayDeque<>();

    /** Grit for one second: 10 per g of vibration, plus a quarter point per percent of gradient over 2%. */
    static double gritRate(double vibrationG, double gradePercent) {
        double steep = Double.isNaN(gradePercent) ? 0 : Math.max(0, Math.abs(gradePercent) - 2) / 4;
        return 10 * vibrationG + steep;
    }

    /** Braking beyond coasting, from two speeds a known time apart. */
    static double braking(double fromMps, double toMps, double seconds) {
        if (seconds <= 0) return 0;
        return Math.max(0, (fromMps - toMps) / seconds - COASTING_DECELERATION);
    }

    /** One accelerometer reading as total acceleration in g. Returns a jump when one has just landed. */
    synchronized JumpDetector.Jump accelerometer(long nanos, double g) {
        if (secondStart < 0) secondStart = nanos;
        if (nanos - secondStart >= 1_000_000_000L) {
            endSecond();
            secondStart = nanos;
        }
        samples++;
        sum += g;
        sumSquares += g * g;
        JumpDetector.Jump jump = detector.feed(nanos, g, Double.isNaN(speed) ? 0 : speed);
        if (jump != null) {
            jumps++;
            lastJump = jump;
            totalAirtime += jump.airtimeSeconds;
            maxAirtime = Math.max(maxAirtime, jump.airtimeSeconds);
            maxDistance = Math.max(maxDistance, jump.distanceMeters());
            maxHeight = Math.max(maxHeight, jump.heightMeters());
            maxLandingG = Math.max(maxLandingG, jump.landingG);
        }
        return jump;
    }

    private void endSecond() {
        if (samples < 10) {
            samples = 0;
            sum = sumSquares = 0;
            return;
        }
        double mean = sum / samples;
        double vibration = Math.sqrt(Math.max(0, sumSquares / samples - mean * mean));
        samples = 0;
        sum = sumSquares = 0;
        if (Double.isNaN(speed) || speed < MOVING_MPS) return;
        double grit = gritRate(vibration, grade);
        movingSeconds++;
        gritSum += grit;
        push(gritWindow, grit);
    }

    /** The bike computer's speed and gradient, about once a second. Either may be NaN when unknown. */
    synchronized void motion(long millis, double speedMps, double gradePercent) {
        grade = gradePercent;
        if (!Double.isNaN(speedMps) && speedAtMillis >= 0 && !Double.isNaN(previousSpeed)) {
            double seconds = (millis - speedAtMillis) / 1000.0;
            if (seconds < 0.5) {
                // Updates closer together than this are too noisy for braking: keep measuring from the last one.
                speed = speedMps;
                return;
            }
            boolean descending = !Double.isNaN(gradePercent) && gradePercent <= DESCENT_GRADE
                    && Math.max(previousSpeed, speedMps) >= DESCENT_MPS;
            if (descending && seconds <= 3) {
                double b = braking(previousSpeed, speedMps, seconds);
                // Count each second of the interval, so a late update doesn't weigh less.
                long count = Math.max(1, Math.round(seconds));
                descentSeconds += count;
                brakingSum += b * count;
                for (int i = 0; i < count; i++) push(flowWindow, b);
            }
        }
        if (!Double.isNaN(speedMps)) {
            speed = speedMps;
            previousSpeed = speedMps;
            speedAtMillis = millis;
        }
    }

    private static void push(ArrayDeque<Double> window, double value) {
        window.addLast(value);
        while (window.size() > WINDOW_SECONDS) window.removeFirst();
    }

    private static double average(ArrayDeque<Double> window) {
        if (window.isEmpty()) return Double.NaN;
        double total = 0;
        for (double v : window) total += v;
        return total / window.size();
    }

    /** Grit over the last minute of riding, NaN before any. */
    synchronized double grit60() {
        return average(gritWindow);
    }

    /** Average Grit per second while moving this ride, NaN before any. */
    synchronized double rideGrit() {
        return movingSeconds == 0 ? Double.NaN : gritSum / movingSeconds;
    }

    /** Flow over the last minute of descending: 10 × average braking beyond coasting, in m/s². */
    synchronized double flow60() {
        double a = average(flowWindow);
        return Double.isNaN(a) ? a : 10 * a;
    }

    /** Flow over all descents this ride. Lower is smoother. */
    synchronized double rideFlow() {
        return descentSeconds == 0 ? Double.NaN : 10 * brakingSum / descentSeconds;
    }

    synchronized void reset() {
        detector.reset();
        secondStart = -1;
        samples = 0;
        sum = sumSquares = 0;
        speed = grade = previousSpeed = Double.NaN;
        speedAtMillis = -1;
        jumps = 0;
        lastJump = null;
        maxAirtime = maxDistance = maxHeight = maxLandingG = totalAirtime = 0;
        movingSeconds = 0;
        gritSum = 0;
        gritWindow.clear();
        descentSeconds = 0;
        brakingSum = 0;
        flowWindow.clear();
    }

    /** The totals as text, to keep them if the extension restarts during a ride. Windows start again. */
    synchronized String save() {
        JumpDetector.Jump j = lastJump;
        return String.format(Locale.ROOT, "1,%d,%.4f,%.4f,%.4f,%.4f,%.4f,%d,%.4f,%d,%.4f,%.4f,%.4f,%.4f",
                jumps, maxAirtime, maxDistance, maxHeight, maxLandingG, totalAirtime, movingSeconds, gritSum,
                descentSeconds, brakingSum, j == null ? 0 : j.airtimeSeconds, j == null ? 0 : j.speedMps,
                j == null ? 0 : j.landingG);
    }

    synchronized boolean restore(String saved) {
        if (saved == null) return false;
        String[] p = saved.split(",");
        if (p.length != 14 || !"1".equals(p[0])) return false;
        try {
            reset();
            jumps = Integer.parseInt(p[1]);
            maxAirtime = Double.parseDouble(p[2]);
            maxDistance = Double.parseDouble(p[3]);
            maxHeight = Double.parseDouble(p[4]);
            maxLandingG = Double.parseDouble(p[5]);
            totalAirtime = Double.parseDouble(p[6]);
            movingSeconds = Long.parseLong(p[7]);
            gritSum = Double.parseDouble(p[8]);
            descentSeconds = Long.parseLong(p[9]);
            brakingSum = Double.parseDouble(p[10]);
            double air = Double.parseDouble(p[11]);
            if (jumps > 0 && air > 0) {
                lastJump = new JumpDetector.Jump(0, air, Double.parseDouble(p[12]), Double.parseDouble(p[13]));
            }
            return true;
        } catch (NumberFormatException e) {
            reset();
            return false;
        }
    }
}
