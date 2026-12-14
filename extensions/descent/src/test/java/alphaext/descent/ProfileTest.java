package alphaext.descent;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ProfileTest {
    @Test
    public void interpolatesElevationBetweenPoints() {
        Profile sample = Profile.sample();
        assertEquals(30_000, sample.total, 1e-9);
        double a = sample.elevation[10], b = sample.elevation[11];
        assertEquals((a + b) / 2, sample.elevationAt(1_050), 1e-9);
        assertEquals(sample.elevation[0], sample.elevationAt(-5), 1e-9);
        assertEquals(sample.elevation[300], sample.elevationAt(40_000), 1e-9);
    }

    @Test
    public void ascentCountsClimbsAndIgnoresDescents() {
        Profile sample = Profile.sample();
        double whole = sample.ascent(0, sample.total);
        // Two climbs of roughly 260 m and 140 m plus small undulations.
        assertTrue("whole " + whole, whole > 380 && whole < 520);
        double descentOnly = sample.ascent(10_500, 15_000);
        assertTrue("descent " + descentOnly, descentOnly < 25);
        assertEquals(0, sample.ascent(5_000, 5_000), 1e-9);
        double split = sample.ascent(0, 15_000) + sample.ascent(15_000, sample.total);
        assertEquals(whole, split, 6);
    }

    @Test
    public void gradeHasTheSignOfTheSlope() {
        Profile sample = Profile.sample();
        assertTrue(sample.grade(7_000, 200) > 2);
        assertTrue(sample.grade(11_500, 200) < -2);
    }

    @Test
    public void gradeColorsRunFromDescentToSteep() {
        assertEquals(0xFF64B5F6, Graph.gradeColor(-5));
        assertEquals(0xFF66BB6A, Graph.gradeColor(0));
        assertEquals(0xFFFDD835, Graph.gradeColor(5));
        assertEquals(0xFF8E0000, Graph.gradeColor(14));
    }

    @Test
    public void findsTheBigDescentAndCountsSwitchbacks() {
        Profile sample = Profile.sample();
        Profile.Descent next = sample.nextDescent(0, 20_000);
        assertTrue("start " + next.start, next.start > 8_000 && next.start < 10_000);
        assertTrue("end " + next.end, next.end > 12_000 && next.end < 17_000);
        assertTrue("drop " + next.drop, next.drop > 200);
        assertEquals(10_500, sample.nextDescent(10_500, 1_000).start, 1e-9);
        // A zigzag down a slope: 100 m north, 100 m south, three times.
        int n = 61;
        double[] lat = new double[n], lon = new double[n], dist = new double[n], ele = new double[n];
        for (int i = 0; i < n; i++) {
            int leg = i / 10, step = i % 10;
            lat[i] = (leg % 2 == 0 ? step : 10 - step) * 0.00009;
            lon[i] = leg * 0.00002;
            dist[i] = i * 10;
            ele[i] = 100 - i;
        }
        assertEquals(5, Profile.of(lat, lon, dist, ele).tightTurns(0, 600).size());
    }
}
