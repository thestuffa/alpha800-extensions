package alphaext.dynamics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.junit.Test;

public class DynamicsTest {
    /**
     * Builds a trace of total acceleration in g with a little road noise, at 100 readings a second or at the
     * ALPHA 800's 20.
     */
    private static final class Trace {
        final List<Double> g = new ArrayList<>();
        final Random random = new Random(7);
        final int rate;

        Trace() {
            this(100);
        }

        Trace(int rate) {
            this.rate = rate;
        }

        Trace hold(double value, double seconds) {
            for (int i = 0; i < Math.round(seconds * rate); i++) g.add(value + (random.nextDouble() - 0.5) * 0.06);
            return this;
        }

        List<JumpDetector.Jump> ride(RideDynamics ride, double speed) {
            List<JumpDetector.Jump> jumps = new ArrayList<>();
            long step = 1_000_000_000L / rate;
            ride.motion(0, speed, 0);
            for (int i = 0; i < g.size(); i++) {
                if (i % rate == 0) ride.motion(i * 1000L / rate, speed, 0);
                JumpDetector.Jump jump = ride.accelerometer(i * step, g.get(i));
                if (jump != null) jumps.add(jump);
            }
            return jumps;
        }
    }

    private static Trace jump(double airSeconds, double landingG) {
        return jump(100, airSeconds, landingG);
    }

    private static Trace jump(int rate, double airSeconds, double landingG) {
        return new Trace(rate).hold(1, 2).hold(0.1, airSeconds).hold(landingG, 0.1).hold(1.2, 0.2).hold(1, 2);
    }

    @Test
    public void findsAJumpWithItsAirtimeDistanceAndHeight() {
        RideDynamics ride = new RideDynamics();
        List<JumpDetector.Jump> jumps = jump(0.5, 2.6).ride(ride, 6);
        assertEquals(1, jumps.size());
        JumpDetector.Jump j = jumps.get(0);
        assertEquals(0.5, j.airtimeSeconds, 0.02);
        assertEquals(3.0, j.distanceMeters(), 0.15);
        assertEquals(0.31, j.heightMeters(), 0.03);
        assertTrue(j.landingG >= 2.5);
        assertEquals(1, ride.jumps);
        assertEquals(0.5, ride.maxAirtime, 0.02);
    }

    @Test
    public void findsJumpsAtTwentyReadingsASecond() {
        List<JumpDetector.Jump> jumps = jump(20, 0.6, 2.2).ride(new RideDynamics(), 6);
        assertEquals(1, jumps.size());
        assertEquals(0.6, jumps.get(0).airtimeSeconds, 0.051);
        assertTrue(jump(20, 0.15, 2.2).ride(new RideDynamics(), 6).isEmpty());
    }

    @Test
    public void aRockGardenIsNotAirtime() {
        // At 20 readings a second rough ground alternates low and high readings.
        Trace rocks = new Trace(20).hold(1, 1);
        for (int i = 0; i < 20; i++) rocks.hold(0.3, 0.05).hold(i % 3 == 0 ? 2.0 : 1.3, 0.05);
        rocks.hold(1, 1);
        assertTrue(rocks.ride(new RideDynamics(), 5).isEmpty());
    }

    @Test
    public void ignoresBumpsSoftLandingsAndSlowRiding() {
        assertTrue(jump(0.1, 2.6).ride(new RideDynamics(), 6).isEmpty());
        assertTrue(jump(0.5, 1.3).ride(new RideDynamics(), 6).isEmpty());
        assertTrue(jump(0.5, 2.6).ride(new RideDynamics(), 1).isEmpty());
    }

    @Test
    public void aLongFallIsNotAJump() {
        // Dropped or thrown: 3.5 s in free fall, then an impact. Nothing, and nothing made of its tail.
        assertTrue(jump(3.5, 4).ride(new RideDynamics(), 6).isEmpty());
    }

    @Test
    public void aShortSpikeInTheAirDoesNotEndTheJump() {
        Trace trace = new Trace().hold(1, 2).hold(0.1, 0.3).hold(0.7, 0.03).hold(0.1, 0.3).hold(2.4, 0.08)
                .hold(1, 2);
        List<JumpDetector.Jump> jumps = trace.ride(new RideDynamics(), 7);
        assertEquals(1, jumps.size());
        assertEquals(0.63, jumps.get(0).airtimeSeconds, 0.03);
    }

    @Test
    public void countsTwoJumpsInARow() {
        Trace trace = new Trace().hold(1, 1).hold(0.1, 0.4).hold(2.2, 0.08).hold(1, 1).hold(0.15, 0.7)
                .hold(3.1, 0.08).hold(1, 1);
        RideDynamics ride = new RideDynamics();
        assertEquals(2, trace.ride(ride, 8).size());
        assertEquals(0.7, ride.maxAirtime, 0.03);
        assertEquals(0.7, ride.lastJump.airtimeSeconds, 0.03);
        assertTrue(ride.maxLandingG >= 3.0);
    }

    @Test
    public void gritGrowsWithVibrationAndGradient() {
        assertEquals(0, RideDynamics.gritRate(0, 0), 1e-9);
        assertEquals(7, RideDynamics.gritRate(0.5, 10), 1e-9);
        assertEquals(7, RideDynamics.gritRate(0.5, -10), 1e-9);

        RideDynamics smooth = new RideDynamics();
        new Trace().hold(1, 30).ride(smooth, 5);
        RideDynamics rough = new RideDynamics();
        Trace bumpy = new Trace();
        for (int i = 0; i < 300; i++) bumpy.hold(i % 2 == 0 ? 1.5 : 0.6, 0.05);
        bumpy.ride(rough, 5);
        assertTrue(smooth.rideGrit() < 0.5);
        assertTrue(rough.rideGrit() > 3);
        assertEquals(rough.rideGrit(), rough.grit60(), 0.5);
    }

    @Test
    public void flowCountsBrakingOnDescentsOnly() {
        assertEquals(0, RideDynamics.braking(8, 7.9, 1), 1e-9);
        assertEquals(1.7, RideDynamics.braking(8, 6, 1), 1e-9);

        RideDynamics ride = new RideDynamics();
        assertTrue(Double.isNaN(ride.rideFlow()));
        ride.motion(0, 8, -10);
        ride.motion(1000, 6, -10); // hard braking: 1.7 beyond coasting
        ride.motion(2000, 6.5, -10); // letting it run
        ride.motion(2300, 6.0, -10); // too soon after the last update to measure braking
        ride.motion(3000, 4, 2); // braking on the flat doesn't count
        assertEquals(2, ride.descentSeconds);
        assertEquals(8.5, ride.rideFlow(), 1e-6);
        assertEquals(8.5, ride.flow60(), 1e-6);
    }

    @Test
    public void keepsTotalsAcrossARestart() {
        RideDynamics ride = new RideDynamics();
        jump(0.5, 2.6).ride(ride, 6);
        ride.motion(5000, 8, -10);
        ride.motion(6000, 6, -10);
        RideDynamics restarted = new RideDynamics();
        assertTrue(restarted.restore(ride.save()));
        assertEquals(1, restarted.jumps);
        assertEquals(ride.maxAirtime, restarted.maxAirtime, 1e-3);
        assertEquals(ride.rideGrit(), restarted.rideGrit(), 1e-3);
        assertEquals(ride.rideFlow(), restarted.rideFlow(), 1e-3);
        assertNotNull(restarted.lastJump);
        assertEquals(ride.lastJump.distanceMeters(), restarted.lastJump.distanceMeters(), 1e-3);
        assertNull(new RideDynamics().restore("2,garbage") ? "" : null);
    }

    @Test
    public void savedTotalsOnlyComeBackToTheSameRide() {
        // The service restarted 10 minutes into a ride, saved 15 s earlier.
        assertTrue(DynamicsExtension.sameRide(15_000, 590, 600));
        // A ride that ended (or was deleted) 2 minutes after 150 s of riding; the new ride is 1 s in.
        assertFalse(DynamicsExtension.sameRide(120_000, 150, 1));
        // Saved without a ride time, or too long ago.
        assertFalse(DynamicsExtension.sameRide(15_000, -1, 600));
        assertFalse(DynamicsExtension.sameRide(31 * 60_000, 590, 2_400));
    }
}
