package alphaext.service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public class LedgerTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = 86_400_000L;

    private static List<Ledger.BikeInfo> bike(double odometer) {
        return Collections.singletonList(new Ledger.BikeInfo("b1", "Trailbike", odometer, true));
    }

    private static Ledger.Item item(Ledger ledger, String kind) {
        return ledger.bikes.get("b1").items.get(kind);
    }

    @Test
    public void newBikeStartsWithDefaultItemsAtZero() {
        Ledger ledger = new Ledger();
        ledger.update(bike(1_234_000), NOW);
        Ledger.Bike b = ledger.active();
        assertEquals("Trailbike", b.name);
        assertTrue(item(ledger, "fork-lowers").on);
        assertFalse(item(ledger, "dropper").on);
        for (Ledger.Status s : ledger.statuses(b, NOW)) assertEquals(0, s.used, 1e-9);
        assertEquals(5, ledger.statuses(b, NOW).size());
    }

    @Test
    public void savedRideCountsItsTimeOnceTheOdometerMoves() {
        Ledger ledger = new Ledger();
        ledger.update(bike(100_000), NOW);
        assertTrue(ledger.rideStarted(NOW));
        assertFalse("the same ride", ledger.rideStarted(NOW + 30_000));
        ledger.rideProgress(1800, 15_000);
        ledger.rideProgress(3600, 30_000);
        Ledger.Bike b = ledger.active();
        // During the ride the item already includes it.
        assertEquals(1, ledger.status(b, item(ledger, "fork-lowers"), NOW).used, 1e-9);
        assertEquals(30, ledger.status(b, item(ledger, "chain"), NOW).used, 1e-9);
        ledger.rideEnded();
        assertNotNull(ledger.pending);
        assertEquals(0, ledger.status(b, item(ledger, "fork-lowers"), NOW).used, 1e-9);
        // Saved: the host's odometer grows by the ride.
        ledger.update(bike(130_000), NOW);
        assertNull(ledger.pending);
        assertEquals(1, ledger.status(b, item(ledger, "fork-lowers"), NOW).used, 1e-9);
        assertEquals(30, ledger.status(b, item(ledger, "chain"), NOW).used, 1e-9);
    }

    @Test
    public void deletedRideIsDroppedAtTheNextStart() {
        Ledger ledger = new Ledger();
        ledger.update(bike(100_000), NOW);
        ledger.rideStarted(NOW);
        ledger.rideProgress(3600, 30_000);
        ledger.rideEnded();
        ledger.update(bike(100_000), NOW);
        assertNotNull(ledger.pending);
        assertTrue(ledger.rideStarted(NOW + DAY));
        assertNull(ledger.pending);
        assertEquals(0, ledger.active().seconds, 1e-9);
    }

    @Test
    public void missedEndIsNoticedByTheNextRide() {
        Ledger ledger = new Ledger();
        ledger.update(bike(100_000), NOW);
        ledger.rideStarted(NOW);
        ledger.rideProgress(3600, 30_000);
        // The extension was unbound before the ride ended; the ride was saved.
        ledger.update(bike(130_000), NOW + DAY);
        assertTrue(ledger.rideStarted(NOW + DAY));
        assertEquals(3600, ledger.active().seconds, 1e-9);
        assertEquals(NOW + DAY, ledger.current.startMillis);
        // And a deleted one is dropped.
        ledger.rideProgress(1800, 10_000);
        assertTrue(ledger.rideStarted(NOW + 2 * DAY));
        assertEquals(3600, ledger.active().seconds, 1e-9);
        assertNull(ledger.pending);
    }

    @Test
    public void servicedAndUsedSoFar() {
        Ledger ledger = new Ledger();
        ledger.update(bike(0), NOW);
        Ledger.Bike b = ledger.active();
        Ledger.Item fork = item(ledger, "fork-lowers");
        ledger.setUsed(b, fork, 52, NOW);
        Ledger.Status s = ledger.status(b, fork, NOW);
        assertTrue(s.due());
        assertEquals("52 h of 50 h", s.usage(false));
        assertEquals("Due · 2 h over", s.left(false));
        ledger.setUsed(b, fork, 0, NOW);
        assertEquals("50 h left", ledger.status(b, fork, NOW).left(false));
    }

    @Test
    public void daysCountOnTheirOwn() {
        Ledger ledger = new Ledger();
        ledger.update(bike(0), NOW);
        Ledger.Bike b = ledger.active();
        Ledger.Status s = ledger.status(b, item(ledger, "sealant"), NOW + 95 * DAY);
        assertTrue(s.due());
        assertEquals("95 of 90 days", s.usage(false));
    }

    @Test
    public void alertNamesWhatIsDue() {
        Ledger ledger = new Ledger();
        ledger.update(bike(0), NOW);
        Ledger.Bike b = ledger.active();
        assertNull(Ledger.alertTitle(ledger.due(b, NOW)));
        ledger.setUsed(b, item(ledger, "fork-lowers"), 55, NOW);
        assertEquals("55 h of 50 h · Trailbike", Ledger.alertDetail(ledger.due(b, NOW), false));
        ledger.setUsed(b, item(ledger, "chain"), 510, NOW);
        List<Ledger.Status> due = ledger.due(b, NOW);
        assertEquals("Service due: Fork lowers, Chain wear check", Ledger.alertTitle(due));
        assertEquals("Fork lowers 55 h of 50 h · Chain wear check 510 of 500 km · Trailbike",
                Ledger.alertDetail(due, false));
        assertEquals("Fork lowers 55 h of 50 h · Chain wear check 317 of 311 mi · Trailbike",
                Ledger.alertDetail(due, true));
    }

    @Test
    public void lateOdometerKeepsDistanceUsed() {
        Ledger ledger = new Ledger();
        ledger.update(Collections.singletonList(new Ledger.BikeInfo("b1", "Trailbike", null, true)), NOW);
        ledger.update(bike(2_000_000), NOW);
        assertEquals(0, ledger.status(ledger.active(), item(ledger, "chain"), NOW).used, 1e-9);
    }

    @Test
    public void withoutSavedBikesRidesCountOnTheLocalBike() {
        Ledger ledger = new Ledger();
        ledger.update(Collections.emptyList(), NOW);
        Ledger.Bike local = ledger.active();
        assertEquals(Ledger.LOCAL_ID, local.id);
        assertTrue(ledger.rideStarted(NOW));
        ledger.rideProgress(5400, 25_000);
        ledger.rideEnded();
        assertNull(ledger.pending);
        ledger.update(Collections.emptyList(), NOW);
        assertEquals(1.5, ledger.status(local, item(ledger, "fork-lowers", Ledger.LOCAL_ID), NOW).used, 1e-9);
        assertEquals(25, ledger.status(local, item(ledger, "chain", Ledger.LOCAL_ID), NOW).used, 1e-9);
        // A saved bike later takes over; the local one keeps its history.
        ledger.update(bike(0), NOW);
        assertEquals("b1", ledger.active().id);
        assertEquals(2, ledger.bikes.size());
    }

    private static Ledger.Item item(Ledger ledger, String kind, String bike) {
        return ledger.bikes.get(bike).items.get(kind);
    }

    @Test
    public void survivesSaving() throws Exception {
        Ledger ledger = new Ledger();
        ledger.update(Arrays.asList(new Ledger.BikeInfo("b1", "Trailbike", 5000.0, true),
                new Ledger.BikeInfo("b2", "Gravel", 9000.0, false)), NOW);
        Ledger.Item fork = item(ledger, "fork-lowers");
        fork.interval = 40;
        ledger.setUsed(ledger.active(), fork, 12, NOW);
        item(ledger, "dropper").on = true;
        ledger.rideStarted(NOW);
        ledger.rideProgress(600, 4000);
        Ledger back = Ledger.fromJson(new org.json.JSONObject(ledger.toJson().toString()));
        back.update(Arrays.asList(new Ledger.BikeInfo("b1", "Trailbike", 5000.0, true),
                new Ledger.BikeInfo("b2", "Gravel", 9000.0, false)), NOW);
        assertEquals(2, back.bikes.size());
        Ledger.Item f = back.bikes.get("b1").items.get("fork-lowers");
        assertEquals(40, f.interval, 1e-9);
        assertTrue(back.bikes.get("b1").items.get("dropper").on);
        assertEquals(600, back.current.seconds, 1e-9);
        assertEquals(12 + 600 / 3600.0, back.status(back.active(), f, NOW).used, 1e-9);
        assertFalse("the ride is already counted", back.rideStarted(NOW));
    }
}
