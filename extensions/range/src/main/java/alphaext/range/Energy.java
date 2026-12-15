package alphaext.range;

import java.util.List;

/**
 * How much e-bike battery the ride takes, as percent of the battery:
 * {@code use = scale × (perKm × km + per100m × hundreds of metres climbed)}.
 *
 * <p>The rates come from the bike's past rides, or from typical e-MTB figures until there are enough of them. The
 * scale is learned on the ride: battery used so far against what the rates expected, pulled towards 1 by a prior
 * worth {@link #PRIOR_PERCENT} of battery, so the first readings (whole percent steps) don't swing it.
 */
final class Energy {
    /** Battery size assumed when the bike doesn't report one. */
    static final double DEFAULT_CAPACITY_WH = 625;
    /** Typical mid-assist e-MTB use: on the flat, and for each 100 m of climbing. */
    static final double FLAT_WH_PER_KM = 5;
    static final double CLIMB_WH_PER_100M = 11;
    /** Battery use (percent) the starting estimate counts for. */
    static final double PRIOR_PERCENT = 8;
    /** With rates learned from past rides, the starting estimate counts for more. */
    static final double LEARNED_PRIOR_PERCENT = 15;
    /** A rise this big is a charge or a battery swap: the ride so far is kept, counting starts again. */
    static final double RECHARGE_PERCENT = 3;
    /** Past rides needed before their rates replace the typical ones. */
    static final int RIDES_TO_LEARN = 3;
    /** Rides that used less than this say too little to learn from. */
    static final double MIN_RIDE_PERCENT = 10;
    /** Below this much climbing per km, a ride counts as flat and "climbing left" isn't shown. */
    static final double FLAT_METERS_PER_KM = 5;

    /** Percent of the battery per km on the flat and per 100 m of climbing. */
    static final class Rates {
        final double perKm;
        final double per100m;
        final boolean learned;

        Rates(double perKm, double per100m, boolean learned) {
            this.perKm = perKm;
            this.per100m = per100m;
            this.learned = learned;
        }

        static Rates typical(Double capacityWh) {
            double capacity = capacityWh != null && capacityWh > 50 ? capacityWh : DEFAULT_CAPACITY_WH;
            return new Rates(FLAT_WH_PER_KM / capacity * 100, CLIMB_WH_PER_100M / capacity * 100, false);
        }

        double use(double meters, double climbMeters) {
            return perKm * meters / 1000 + per100m * climbMeters / 100;
        }
    }

    /** One finished ride on a bike, as kept for learning. */
    static final class Ride {
        final double meters;
        final double climbMeters;
        final double usedPercent;

        Ride(double meters, double climbMeters, double usedPercent) {
            this.meters = meters;
            this.climbMeters = climbMeters;
            this.usedPercent = usedPercent;
        }
    }

    /**
     * Rates from past rides on this bike. Least squares on the rides that used enough battery; when they are too
     * alike to separate flat from climbing (or the fit comes out negative), the typical split scaled to their total.
     */
    static Rates learn(List<Ride> rides, Double capacityWh) {
        Rates typical = Rates.typical(capacityWh);
        double xx = 0, xy = 0, yy = 0, xu = 0, yu = 0, used = 0, expected = 0;
        int n = 0;
        for (Ride ride : rides) {
            if (ride.usedPercent < MIN_RIDE_PERCENT || ride.meters < 1000) continue;
            double x = ride.meters / 1000, y = ride.climbMeters / 100, u = ride.usedPercent;
            xx += x * x;
            xy += x * y;
            yy += y * y;
            xu += x * u;
            yu += y * u;
            used += u;
            expected += typical.use(ride.meters, ride.climbMeters);
            n++;
        }
        if (n < RIDES_TO_LEARN) return typical;
        double det = xx * yy - xy * xy;
        // Rides need different mixes of distance and climbing (det relative to the sums) to tell the rates apart.
        if (det > 0.05 * xx * yy) {
            double perKm = (xu * yy - yu * xy) / det;
            double per100m = (yu * xx - xu * xy) / det;
            if (perKm > 0 && per100m > 0) return new Rates(perKm, per100m, true);
        }
        double scale = used / expected;
        return new Rates(typical.perKm * scale, typical.per100m * scale, true);
    }

    final Rates rates;
    private final double prior;

    // The ride since the battery was first seen (or last recharged).
    private Double startBattery;
    private double startMeters;
    private double startClimb;
    // Earlier parts of the ride, before a recharge.
    private double usedBefore;
    private double expectedBefore;
    private double metersBefore;
    private double climbBefore;

    private double battery = Double.NaN;
    private double meters;
    private double climb;

    Energy(Rates rates) {
        this.rates = rates;
        this.prior = rates.learned ? LEARNED_PRIOR_PERCENT : PRIOR_PERCENT;
    }

    /** A reading from the ride: battery percent, ride distance and total climbing so far. */
    void update(double batteryPercent, double rideMeters, double rideClimb) {
        if (startBattery == null) {
            start(batteryPercent, rideMeters, rideClimb);
        } else if (batteryPercent >= battery + RECHARGE_PERCENT) {
            usedBefore += Math.max(0, startBattery - battery);
            expectedBefore += rates.use(meters - startMeters, climb - startClimb);
            metersBefore += meters - startMeters;
            climbBefore += climb - startClimb;
            start(batteryPercent, rideMeters, rideClimb);
        }
        battery = batteryPercent;
        meters = Math.max(meters, rideMeters);
        climb = Math.max(climb, rideClimb);
    }

    private void start(double batteryPercent, double rideMeters, double rideClimb) {
        startBattery = batteryPercent;
        startMeters = rideMeters;
        startClimb = rideClimb;
        meters = rideMeters;
        climb = rideClimb;
    }

    boolean started() { return startBattery != null; }

    double battery() { return battery; }

    /** Battery used on the ride, in percent of the battery. */
    double used() {
        return startBattery == null ? 0 : usedBefore + Math.max(0, startBattery - battery);
    }

    /** Distance and climbing ridden while the battery was known. */
    double meters() { return startBattery == null ? 0 : metersBefore + meters - startMeters; }

    double climb() { return startBattery == null ? 0 : climbBefore + climb - startClimb; }

    /** How this ride compares with the rates: 1.2 means it takes 20% more than they expect. */
    double scale() {
        double expected = startBattery == null ? 0 : expectedBefore + rates.use(meters - startMeters,
                climb - startClimb);
        return (used() + prior) / (expected + prior);
    }

    /** True once the ride has used enough battery that the estimate is mostly this ride's. */
    boolean settled() { return used() >= prior; }

    /** Battery percent needed for this much more distance and climbing. */
    double need(double meters, double climbMeters) {
        return scale() * rates.use(meters, climbMeters);
    }

    /** Climbing per km on this ride so far, or null before the first km. */
    Double climbPerKm() {
        double m = meters();
        return m < 1000 ? null : climb() / (m / 1000);
    }

    /** Kilometres the battery has left with the same mix of climbing as the ride so far, or null before it's known. */
    Double kmLeft() {
        if (!started()) return null;
        Double mix = climbPerKm();
        double perKm = need(1000, mix == null ? 0 : mix);
        return perKm <= 0 ? null : Math.max(0, battery) / perKm;
    }

    /** Metres of climbing the battery has left with the ride's mix, or null on a flat ride. */
    Double climbLeft() {
        Double km = kmLeft();
        Double mix = climbPerKm();
        if (km == null || mix == null || mix < FLAT_METERS_PER_KM) return null;
        return km * mix;
    }

    /** The finished ride, for learning; null when it says too little. */
    Ride ride() {
        return started() ? new Ride(meters(), climb(), used()) : null;
    }

    /** Saved and restored when the service is stopped during a ride. */
    double[] state() {
        return new double[] {startBattery == null ? Double.NaN : startBattery, startMeters, startClimb, usedBefore,
                expectedBefore, metersBefore, climbBefore, battery, meters, climb};
    }

    void restore(double[] s) {
        if (s.length != 10 || Double.isNaN(s[0])) return;
        startBattery = s[0];
        startMeters = s[1];
        startClimb = s[2];
        usedBefore = s[3];
        expectedBefore = s[4];
        metersBefore = s[5];
        climbBefore = s[6];
        battery = s[7];
        meters = s[8];
        climb = s[9];
    }
}
