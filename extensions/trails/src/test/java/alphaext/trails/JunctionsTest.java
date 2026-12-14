package alphaext.trails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class JunctionsTest {
    private static final double LAT0 = 44.18, LON0 = 8.34;

    /** A trail through points given as meters east and north of a reference point. */
    private static Trail trail(String key, long id, String name, int scale, int oneway, double... xy) {
        double[] lat = new double[xy.length / 2], lon = new double[xy.length / 2];
        for (int i = 0; i < lat.length; i++) {
            lon[i] = LON0 + xy[2 * i] / Geo.metersPerDegreeLon(LAT0);
            lat[i] = LAT0 + xy[2 * i + 1] / Geo.METERS_PER_DEGREE_LAT;
        }
        return new Trail(key, id, name, scale, -1, oneway, false, "path", lat, lon);
    }

    private static double lat(double y) { return LAT0 + y / Geo.METERS_PER_DEGREE_LAT; }

    private static double lon(double x) { return LON0 + x / Geo.metersPerDegreeLon(LAT0); }

    private static Junctions.Junction ahead(List<Trail> trails, Trail on, int direction, double x, double y) {
        Matcher.Match match = new Matcher.Match(on, 1, true, direction);
        return Junctions.ahead(trails, match, lat(y), lon(x));
    }

    @Test
    public void threeWayJunctionLeftToRight() {
        Trail a = trail("a", 1, "Main", 1, 0, 0, 0, 0, 300);
        Trail b = trail("b", 2, "Rollercoaster", 2, 0, 0, 100, 100, 100);
        Trail c = trail("c", 3, "Ridge", 3, 0, 0, 100, -80, 160);
        Junctions.Junction j = ahead(Arrays.asList(a, b, c), a, 1, 0, 10);
        assertNotNull(j);
        assertEquals(90, j.distanceMeters, 3);
        assertEquals(3, j.branches.size());
        assertEquals("Ridge", j.branches.get(0).trail.name);
        assertEquals("↖", j.branches.get(0).arrow());
        assertTrue(j.branches.get(1).continuing);
        assertEquals("↑", j.branches.get(1).arrow());
        assertEquals("Right: Rollercoaster (S2)", j.branches.get(2).describe());
        assertEquals("→ \uD83D\uDD34 Rollercoaster", j.branches.get(2).alertText());
        assertTrue(j.worthTelling());
    }

    @Test
    public void ridingAgainstTheDrawingDirection() {
        Trail a = trail("a", 1, "Main", 1, 0, 0, 0, 0, 300);
        Trail b = trail("b", 2, "Side", 1, 0, 0, 100, 100, 100);
        Junctions.Junction j = ahead(Arrays.asList(a, b), a, -1, 0, 200);
        assertNotNull(j);
        assertEquals(100, j.distanceMeters, 3);
        // Heading south, east is on the left.
        assertEquals("←", j.branches.get(0).arrow());
        assertEquals("Side", j.branches.get(0).trail.name);
    }

    @Test
    public void wayCutAtTheJunctionStillContinues() {
        Trail a1 = trail("a1", 1, "Main", 1, 0, 0, 0, 0, 100);
        Trail a2 = trail("a2", 4, "Main", 1, 0, 0, 100, 0, 300);
        Trail b = trail("b", 2, "Side", 1, 0, 0, 100, 100, 100);
        Junctions.Junction j = ahead(Arrays.asList(a1, a2, b), a1, 1, 0, 20);
        assertNotNull(j);
        assertEquals(2, j.branches.size());
        assertTrue(j.branches.get(0).continuing);
        assertEquals("Side", j.branches.get(1).trail.name);
    }

    @Test
    public void followsASingleContinuationToTheNextJunction() {
        Trail a1 = trail("a1", 1, "Main", 1, 0, 0, 0, 0, 100);
        Trail a2 = trail("a2", 4, null, -1, 0, 0, 100, 0, 300);
        Trail b = trail("b", 2, "Side", 1, 0, 0, 200, 100, 200);
        Junctions.Junction j = ahead(Arrays.asList(a1, a2, b), a1, 1, 0, 60);
        assertNotNull(j);
        assertEquals(140, j.distanceMeters, 3);
    }

    @Test
    public void theSamePathTwiceIsNoJunction() {
        Trail osm = trail("osm", 1, "Main", 1, 0, 0, 0, 0, 300);
        Trail file = trail("p1_x", -5, "Main", 1, 0, 3, 0, 3, 300);
        assertNull(ahead(Arrays.asList(osm, file), osm, 1, 0, 10));
    }

    @Test
    public void noDirectionNoJunction() {
        Trail a = trail("a", 1, "Main", 1, 0, 0, 0, 0, 300);
        Trail b = trail("b", 2, "Side", 1, 0, 0, 100, 100, 100);
        assertNull(ahead(Arrays.asList(a, b), a, 0, 0, 10));
    }

    @Test
    public void tooFarAheadIsIgnored() {
        Trail a = trail("a", 1, "Main", 1, 0, 0, 0, 0, 400);
        Trail b = trail("b", 2, "Side", 1, 0, 0, 300, 100, 300);
        assertNull(ahead(Arrays.asList(a, b), a, 1, 0, 10));
    }

    @Test
    public void oneWayAgainstYouIsNoEntry() {
        Trail a = trail("a", 1, "Main", 1, 0, 0, 0, 0, 300);
        // Drawn going east but only ridable westwards.
        Trail b = trail("b", 2, "Exit", 2, -1, 0, 100, 100, 100);
        Junctions.Junction j = ahead(Arrays.asList(a, b), a, 1, 0, 10);
        assertNotNull(j);
        Junctions.Branch exit = j.branches.get(1);
        assertTrue(exit.noEntry());
        assertEquals("Right: Exit (S2, no entry)", exit.describe());
        assertEquals("→ \uD83D\uDD34 Exit ⛔", exit.alertText());
        assertFalse(j.branches.get(0).noEntry());
    }

    @Test
    public void unnamedUngradedSideTrackIsNotWorthAnAlert() {
        Trail a = trail("a", 1, "Main", 1, 0, 0, 0, 0, 300);
        Trail b = trail("b", 2, null, -1, 0, 0, 100, 100, 100);
        Junctions.Junction j = ahead(Arrays.asList(a, b), a, 1, 0, 10);
        assertNotNull(j);
        assertFalse(j.worthTelling());
    }

    @Test
    public void arrows() {
        assertEquals("↑", Junctions.arrow(10));
        assertEquals("↗", Junctions.arrow(45));
        assertEquals("←", Junctions.arrow(-90));
        assertEquals("↘", Junctions.arrow(160));
        assertEquals("Bear left", Junctions.words(-40));
        assertEquals("Straight on", Junctions.words(5));
        assertEquals("Sharp right", Junctions.words(150));
    }
}
