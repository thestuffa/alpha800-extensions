package alphaext.safety;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class CrashDetectorTest {
    private static final double G = 9.80665;

    /** Drives the detector: 50 accelerometer samples and one speed a second. */
    private static final class Ride {
        final CrashDetector detector = new CrashDetector(CrashDetector.Sensitivity.MEDIUM);
        final List<CrashDetector.Event> events = new ArrayList<>();
        long now = 0;
        /** Gravity along y while upright, as when the computer stands on the bars. */
        double[] gravity = {0, G, 0};

        void ride(long ms, double speed) {
            long end = now + ms;
            while (now < end) {
                now += 20;
                record(detector.accel(now, gravity[0], gravity[1] + 0.5 * Math.sin(now / 50.0), gravity[2]));
                if (now % 1_000 == 0) record(detector.speed(now, speed));
            }
        }

        void impact(double g) {
            now += 20;
            record(detector.accel(now, 0, g * G, 0));
        }

        void lieOnSide() {
            gravity = new double[] {G, 0, 0};
        }

        void record(CrashDetector.Event event) {
            if (event != null) events.add(event);
        }
    }

    @Test
    public void crashThenStillStartsTheCountdownAndSends() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.impact(8);
        r.ride(3_000, 0.2);
        r.ride(20_000, 0);
        assertEquals(List.of(CrashDetector.Event.COUNTDOWN), r.events);
        assertEquals(CrashDetector.State.COUNTDOWN, r.detector.state());
        assertTrue(r.detector.impactG() >= 8);
        r.ride(61_000, 0);
        assertEquals(List.of(CrashDetector.Event.COUNTDOWN, CrashDetector.Event.SEND), r.events);
    }

    @Test
    public void hardLandingAndRidingOnIsNothing() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.impact(9);
        r.ride(30_000, 5);
        assertEquals(List.of(), r.events);
        assertEquals(CrashDetector.State.WATCHING, r.detector.state());
    }

    @Test
    public void softBumpIsIgnored() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.impact(3);
        r.ride(40_000, 0);
        assertEquals(List.of(), r.events);
    }

    @Test
    public void impactWhileStandingIsIgnored() {
        // Dropping the bike at a stop.
        Ride r = new Ride();
        r.ride(30_000, 6);
        r.ride(30_000, 0);
        r.impact(9);
        r.ride(40_000, 0);
        assertEquals(List.of(), r.events);
    }

    @Test
    public void ridingOnDuringTheCountdownCancels() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.impact(8);
        r.ride(20_000, 0);
        r.ride(10_000, 4);
        assertEquals(List.of(CrashDetector.Event.COUNTDOWN, CrashDetector.Event.CANCELLED), r.events);
    }

    @Test
    public void imOkAfterSendingSaysSo() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.impact(8);
        r.ride(90_000, 0);
        assertEquals(CrashDetector.State.SENT, r.detector.state());
        assertEquals(CrashDetector.Event.CANCELLED_AFTER_SENDING, r.detector.cancel());
        assertNull(r.detector.cancel());
    }

    @Test
    public void slowTipOverWithoutImpactCounts() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.ride(2_000, 0.5);
        r.lieOnSide();
        r.ride(30_000, 0);
        assertEquals(List.of(CrashDetector.Event.COUNTDOWN), r.events);
        assertTrue(r.detector.tipped());
    }

    @Test
    public void stoppingUprightIsNothing() {
        Ride r = new Ride();
        r.ride(60_000, 6);
        r.ride(120_000, 0);
        assertEquals(List.of(), r.events);
    }

    @Test
    public void sensitivityChangesTheThreshold() {
        Ride r = new Ride();
        r.detector.setSensitivity(CrashDetector.Sensitivity.LOW);
        r.ride(60_000, 6);
        r.impact(6);
        r.ride(40_000, 0);
        assertEquals(List.of(), r.events);
        r.detector.setSensitivity(CrashDetector.Sensitivity.HIGH);
        r.ride(60_000, 6);
        r.impact(4);
        r.ride(40_000, 0);
        assertEquals(List.of(CrashDetector.Event.COUNTDOWN), r.events);
    }
}
