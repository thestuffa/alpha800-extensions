package alphaext.range;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class EnergyTest {
    private static final double CAPACITY = 625;

    /** A rider who uses exactly {@code factor} times the typical rates, read in whole percent like a real bike. */
    private static Energy ride(Energy.Rates rates, double factor, double km, double climbPerKm) {
        Energy energy = new Energy(rates);
        Energy.Rates truth = Energy.Rates.typical(CAPACITY);
        for (double m = 0; m <= km * 1000; m += 100) {
            double climb = m / 1000 * climbPerKm;
            double used = factor * truth.use(m, climb);
            energy.update(Math.ceil(100 - used), m, climb);
        }
        return energy;
    }

    @Test
    public void typicalRatesFollowTheCapacity() {
        Energy.Rates small = Energy.Rates.typical(400.0);
        Energy.Rates unknown = Energy.Rates.typical(null);
        assertEquals(5 / 400.0 * 100, small.perKm, 1e-9);
        assertEquals(11 / 625.0 * 100, unknown.per100m, 1e-9);
        assertFalse(unknown.learned);
    }

    @Test
    public void startsFromTheTypicalRates() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(90, 0, 0);
        assertEquals(1, energy.scale(), 1e-9);
        // 10 km and 500 m of climbing: 50 Wh + 55 Wh of 625 Wh.
        assertEquals(105 / 625.0 * 100, energy.need(10_000, 500), 1e-9);
        assertFalse(energy.settled());
    }

    @Test
    public void learnsAHungrierRider() {
        Energy energy = ride(Energy.Rates.typical(CAPACITY), 1.5, 20, 40);
        assertTrue(energy.settled());
        assertEquals(1.5, energy.scale(), 0.15);
    }

    @Test
    public void learnsAThriftyRider() {
        Energy energy = ride(Energy.Rates.typical(CAPACITY), 0.6, 25, 30);
        assertEquals(0.6, energy.scale(), 0.1);
    }

    @Test
    public void countsOnlyTheRideSinceTheBatteryAppeared() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(80, 5_000, 200);
        energy.update(75, 9_000, 300);
        assertEquals(5, energy.used(), 1e-9);
        assertEquals(4_000, energy.meters(), 1e-9);
        assertEquals(100, energy.climb(), 1e-9);
    }

    @Test
    public void keepsTheRideAcrossARecharge() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(60, 0, 0);
        energy.update(40, 10_000, 600);
        energy.update(95, 10_000, 600); // swapped batteries
        energy.update(90, 13_000, 700);
        assertEquals(25, energy.used(), 1e-9);
        assertEquals(13_000, energy.meters(), 1e-9);
        assertEquals(700, energy.climb(), 1e-9);
        assertEquals(90, energy.battery(), 1e-9);
    }

    @Test
    public void ignoresOnePercentFlicker() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(70, 0, 0);
        energy.update(68, 2_000, 50);
        energy.update(69, 2_100, 50);
        assertEquals(1, energy.used(), 1e-9);
        assertEquals(70, energy.state()[0], 1e-9);
    }

    @Test
    public void rangeLeftUsesTheRidesMix() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(50, 0, 0);
        energy.update(50, 10_000, 400);
        Energy.Rates r = energy.rates;
        double perKm = energy.scale() * (r.perKm + r.per100m * 0.4); // 40 m of climbing per km
        assertEquals(50 / perKm, energy.kmLeft(), 1e-9);
        assertEquals(50 / perKm * 40, energy.climbLeft(), 1e-9);
    }

    @Test
    public void noClimbingLeftOnAFlatRide() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(50, 0, 0);
        energy.update(49, 10_000, 20);
        assertNotNull(energy.kmLeft());
        assertNull(energy.climbLeft());
    }

    @Test
    public void nothingBeforeTheFirstReading() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        assertNull(energy.kmLeft());
        assertNull(energy.ride());
        assertEquals(0, energy.used(), 1e-9);
    }

    @Test
    public void restoresAfterTheServiceRestarts() {
        Energy first = ride(Energy.Rates.typical(CAPACITY), 1.3, 12, 35);
        Energy second = new Energy(Energy.Rates.typical(CAPACITY));
        second.restore(first.state());
        assertEquals(first.used(), second.used(), 1e-9);
        assertEquals(first.scale(), second.scale(), 1e-9);
        assertEquals(first.kmLeft(), second.kmLeft(), 1e-9);
    }

    @Test
    public void learnsBothRatesFromVariedRides() {
        // This bike takes 1.0 %/km on the flat and 2.5 % per 100 m.
        List<Energy.Ride> rides = new ArrayList<>();
        double[][] mixes = {{30_000, 600}, {20_000, 1_100}, {45_000, 400}, {15_000, 900}};
        for (double[] m : mixes) rides.add(new Energy.Ride(m[0], m[1], m[0] / 1000 * 1.0 + m[1] / 100 * 2.5));
        Energy.Rates rates = Energy.learn(rides, CAPACITY);
        assertTrue(rates.learned);
        assertEquals(1.0, rates.perKm, 1e-6);
        assertEquals(2.5, rates.per100m, 1e-6);
    }

    @Test
    public void scalesTheTypicalSplitWhenRidesAreAlike() {
        Energy.Rates typical = Energy.Rates.typical(CAPACITY);
        List<Energy.Ride> rides = new ArrayList<>();
        for (int i = 1; i <= 3; i++) {
            double m = 10_000 * i, climb = 300 * i;
            rides.add(new Energy.Ride(m, climb, 2 * typical.use(m, climb)));
        }
        Energy.Rates rates = Energy.learn(rides, CAPACITY);
        assertTrue(rates.learned);
        assertEquals(2 * typical.perKm, rates.perKm, 1e-9);
        assertEquals(2 * typical.per100m, rates.per100m, 1e-9);
    }

    @Test
    public void needsThreeUsefulRides() {
        List<Energy.Ride> rides = Arrays.asList(new Energy.Ride(30_000, 800, 40), new Energy.Ride(20_000, 500, 30),
                new Energy.Ride(5_000, 100, 4)); // too short to count
        assertFalse(Energy.learn(rides, CAPACITY).learned);
    }

    @Test
    public void planGuessesClimbingFromTheRide() {
        Energy energy = new Energy(Energy.Rates.typical(CAPACITY));
        energy.update(70, 0, 0);
        energy.update(70, 10_000, 500);
        Plan plan = Plan.of(energy, 8_000.0, null);
        assertTrue(plan.climbGuessed);
        assertEquals(400, plan.climbMeters, 1e-9);
        assertEquals(70 - energy.need(8_000, 400), plan.arrive, 1e-9);
        Plan given = Plan.of(energy, 8_000.0, 100.0);
        assertFalse(given.climbGuessed);
        assertTrue(given.arrive > plan.arrive);
        assertNull(Plan.of(energy, null, 100.0));
    }

    @Test
    public void warnsOnceAndAgainAfterRecovering() {
        Plan.Warning warning = new Plan.Warning();
        assertEquals(Plan.Warning.NONE, warning.check(30, 10));
        assertEquals(Plan.Warning.LOW, warning.check(9, 10));
        assertEquals(Plan.Warning.NONE, warning.check(8, 10));
        assertEquals(Plan.Warning.NONE, warning.check(11, 10)); // not far enough above the reserve to re-arm
        assertEquals(Plan.Warning.NONE, warning.check(9.5, 10));
        assertEquals(Plan.Warning.EMPTY, warning.check(-2, 10));
        assertEquals(Plan.Warning.NONE, warning.check(-5, 10));
        assertEquals(Plan.Warning.NONE, warning.check(14, 10));
        assertEquals(Plan.Warning.LOW, warning.check(5, 10));
    }
}
