package alphaext.climbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class ProfileTest {
    private static Profile of(double[][] shape) {
        List<double[]> points = new ArrayList<>();
        for (double[] s : shape) points.add(new double[] {s[0], 0, 0, s[1]});
        return Profile.of(points, Double.NaN);
    }

    @Test
    public void findsAClimbAfterAFlat() {
        Profile p = of(new double[][] {{0, 100}, {1000, 100}, {2000, 180}, {3000, 180}});
        assertEquals(1, p.climbs.size());
        Profile.Climb c = p.climbs.get(0);
        assertEquals(1000, c.start, 100);
        assertEquals(2000, c.end, 100);
        assertEquals(80, c.gain, 3);
        assertEquals(0.08, c.grade(), 0.015); // smoothing widens the ends a little
        assertFalse(Profile.onClimb(c));
    }

    @Test
    public void skipsSmallRises() {
        assertTrue(of(new double[][] {{0, 100}, {500, 115}, {1500, 100}}).climbs.isEmpty()); // too little gain
        assertTrue(of(new double[][] {{0, 100}, {3000, 140}}).climbs.isEmpty()); // too gentle
    }

    @Test
    public void splitsClimbsAtADip() {
        Profile p = of(new double[][] {{0, 100}, {1000, 170}, {1400, 140}, {2400, 220}});
        assertEquals(2, p.climbs.size());
        assertTrue(p.climbs.get(1).start > p.climbs.get(0).end);
    }

    @Test
    public void aSmallDipStaysOneClimb() {
        Profile p = of(new double[][] {{0, 100}, {1000, 170}, {1100, 165}, {2000, 240}});
        assertEquals(1, p.climbs.size());
        assertEquals(140, p.climbs.get(0).gain, 5);
    }

    @Test
    public void startsAtTheLowestPointBeforeIt() {
        Profile p = of(new double[][] {{0, 100}, {200, 104}, {800, 80}, {1800, 160}});
        assertEquals(800, p.climbs.get(0).start, 100);
    }

    @Test
    public void ridingUpAClimbCountsAsOnIt() {
        Profile p = of(new double[][] {{0, 100}, {1500, 220}, {2000, 220}});
        assertTrue(Profile.onClimb(p.next()));
    }

    @Test
    public void steepestIsAtLeastTheAverage() {
        Profile p = of(new double[][] {{0, 100}, {500, 120}, {800, 180}, {1500, 200}});
        Profile.Climb c = p.next();
        assertTrue(c.steepest > c.grade() * 1.5);
    }

    @Test
    public void emptyRoad() {
        Profile p = Profile.of(new ArrayList<>(), Double.NaN);
        assertNull(p.next());
        assertEquals(0, p.length(), 0);
    }

    @Test
    public void sampleHasTwoClimbs() {
        Profile p = Profile.sample();
        assertEquals(2, p.climbs.size());
        assertEquals(3_300, p.unsureFrom, 0);
    }

    @Test
    public void courseFromTheRidersProgress() {
        // Due north from 40°N, 100 m apart (about 0.0009°), rising 8 m per point after the first kilometre.
        int n = 60;
        double[] lat = new double[n], lon = new double[n], ele = new double[n];
        for (int i = 0; i < n; i++) {
            lat[i] = 40 + i * 100 / Geo.METERS_PER_DEGREE_LAT;
            lon[i] = 2;
            ele[i] = i < 10 ? 300 : 300 + (i - 10) * 8;
        }
        ele[3] = Double.NaN;
        Profile p = Profile.course(lat, lon, ele, 500, 2_000);
        assertEquals(2_000, p.length(), 25);
        assertEquals(1, p.climbs.size());
        assertEquals(500, p.climbs.get(0).start, 120);
        assertNull(Profile.course(lat, lon, ele, 10_000, 2_000));
    }
}
