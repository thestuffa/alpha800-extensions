package alphaext.trails;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class TrailsTest {
    /** A tile built by trail-tiles/build_tiles.py from Finale Ligure OSM data (© OSM contributors, ODbL). */
    private static List<Trail> finale() throws Exception {
        try (InputStream in = TrailsTest.class.getResourceAsStream("/tile-2209-417.json")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return Tiles.parse(new Tiles.Tile(2209, 417), new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    private static Trail find(List<Trail> trails, long id) {
        for (Trail trail : trails) if (trail.id == id) return trail;
        throw new AssertionError("No way " + id);
    }

    /** A straight line north from (lat, lon), points every ~11 m. */
    private static Trail line(long id, int scale, int oneway, double lat, double lon, int points) {
        double[] a = new double[points], b = new double[points];
        for (int i = 0; i < points; i++) {
            a[i] = lat + i * 0.0001;
            b[i] = lon;
        }
        return new Trail("t" + id, id, "T" + id, scale, -1, oneway, false, "path", a, b);
    }

    @Test
    public void readsJson() {
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) Json.parse(
                "{\"a\": [1, -2.5e1, true, null], \"b\": \"x\\\"y\\u00e9\", \"c\": {}}");
        assertEquals(Arrays.asList(1.0, -25.0, true, null), map.get("a"));
        assertEquals("x\"yé", map.get("b"));
        assertEquals(Collections.emptyMap(), map.get("c"));
    }

    @Test
    public void parsesATile() throws Exception {
        List<Trail> trails = finale();
        assertEquals(14, trails.size());
        Trail ruggetta = find(trails, 525107701L);
        assertEquals("Ruggetta", ruggetta.name);
        assertEquals(1, ruggetta.scale);
        assertEquals("S1", ruggetta.label());
        assertEquals(Trail.BLUE, ruggetta.color());
        assertEquals(44.188, ruggetta.lat[0], 0.01);
        assertEquals(8.342, ruggetta.lon[0], 0.01);
        Trail calvisio = find(trails, 1111615314L);
        assertEquals(2, calvisio.scale);
        assertEquals(Trail.RED, calvisio.color());
        Trail track = find(trails, 508388517L);
        assertFalse(track.graded());
        assertEquals("track", track.highway);
        assertEquals(Trail.GRAY, track.color());
        Trail unnamed = find(trails, 60334382L);
        assertNull(unnamed.name);
        assertEquals("Unnamed trail", unnamed.displayName());
        assertEquals("t2209_417_0", trails.get(0).key);
    }

    @Test
    public void readsCoverageAndTileFields() {
        Set<Long> cells = Tiles.coverage("{\"v\":1,\"cellDegrees\":0.25,\"cells\":[[176,33],[-2,-18]]}");
        assertTrue(cells.contains(new Tiles.Tile(2209, 417).cell()));
        assertTrue(cells.contains(Tiles.Tile.at(-0.5, -4.5).cell()));
        assertFalse(cells.contains(Tiles.Tile.at(45.5, 8.5).cell()));
        List<Trail> trails = Tiles.parse(new Tiles.Tile(0, 0), "{\"v\":1,\"w\":[{\"i\":5,\"s\":-1,\"m\":3,\"o\":-1,"
                + "\"x\":1,\"h\":\"path\",\"p\":[1000000,2000000,10,-20]}]}");
        Trail trail = trails.get(0);
        assertEquals(5, trail.id);
        assertNull(trail.name);
        assertEquals(-1, trail.oneway);
        assertTrue(trail.noBikes);
        assertEquals("Hard", trail.label());
        assertEquals(Trail.GRAY, trail.color());
        assertEquals(1.00001, trail.lat[1], 1e-9);
        assertEquals(1.99998, trail.lon[1], 1e-9);
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsUnknownTileVersions() {
        Tiles.parse(new Tiles.Tile(0, 0), "{\"v\":2,\"w\":[]}");
    }

    @Test
    public void tilesCoverTheRiderAndTheCourse() {
        Tiles.Tile tile = Tiles.Tile.at(44.1884, 8.3426);
        assertEquals("2209_417", tile.key());
        assertTrue(tile.url().endsWith("/v1/2209/417.json"));
        assertEquals(0, tile.distanceMeters(44.1884, 8.3426), 1e-9);
        assertEquals(Tiles.cellKey(176, 33), tile.cell());
        assertEquals(Tiles.cellKey(-1, -1), Tiles.Tile.at(-0.01, -0.01).cell());
        List<Tiles.Tile> around = Tiles.around(44.1884, 8.3426, 1_500);
        assertEquals(tile, around.get(0));
        assertTrue(around.size() >= 4 && around.size() <= 9);
        // A 5 km course heading east crosses about 4 squares; with a 300 m margin it may touch the next row.
        List<Tiles.Tile> along = Tiles.along(new double[] {44.1884, 44.1884}, new double[] {8.3426, 8.4053}, 300, 200);
        assertEquals(tile, along.get(0));
        assertTrue(along.size() >= 4 && along.size() <= 12);
        assertEquals(3, Tiles.along(new double[] {44.1884, 44.1884}, new double[] {8.3426, 8.4053}, 300, 3).size());
    }

    @Test
    public void matchesTheTrailBeingRidden() throws Exception {
        List<Trail> trails = finale();
        // Midway along Ruggetta, whose way is drawn heading south there.
        double lat = (44.1884452 + 44.188323) / 2, lon = (8.3426855 + 8.3426953) / 2;
        Matcher.Match match = Matcher.match(trails, lat, lon, 180.0, null);
        assertNotNull(match);
        assertTrue(match.onTrail);
        assertEquals("Ruggetta", match.trail.name);
        assertEquals(1, match.direction);
        assertEquals(-1, Matcher.match(trails, lat, lon, 0.0, null).direction);
        assertEquals(0, Matcher.match(trails, lat, lon, null, null).direction);
        // Off to the east there is nothing to ride, but there is a nearest trail.
        Matcher.Match off = Matcher.match(trails, 44.1884, 8.3520, null, null);
        assertNotNull(off);
        assertFalse(off.onTrail);
        assertTrue(off.distanceMeters > Matcher.ON_TRAIL_M);
        assertNull(Matcher.match(trails, 44.30, 8.50, null, null));
    }

    @Test
    public void prefersTheAlignedTrailAndKeepsThePreviousOne() {
        // A trail running north and a crossing one running east, meeting near the rider.
        Trail north = line(1, 1, 0, 44.0, 8.0, 20);
        double[] a = new double[20], b = new double[20];
        for (int i = 0; i < 20; i++) {
            a[i] = 44.0009;
            b[i] = 7.999 + i * 0.0001;
        }
        Trail east = new Trail("t2", 2, "East", 3, -1, 0, false, "path", a, b);
        List<Trail> both = Arrays.asList(north, east);
        // 4 m from the east trail and 7 m from the north one, but riding north: the north trail wins.
        double lat = 44.0009 + 4 / Geo.METERS_PER_DEGREE_LAT;
        double lon = 8.0 + 7 / Geo.metersPerDegreeLon(44.0);
        assertEquals(1, Matcher.match(both, lat, lon, 0.0, null).trail.id);
        assertEquals(2, Matcher.match(both, lat, lon, 90.0, null).trail.id);
        // Drifting 25 m off the north trail keeps it when it was the previous match, and loses it otherwise.
        double far = 8.0 + 25 / Geo.metersPerDegreeLon(44.0);
        assertTrue(Matcher.match(Collections.singletonList(north), 44.0005, far, 0.0, north).onTrail);
        assertFalse(Matcher.match(Collections.singletonList(north), 44.0005, far, 0.0, null).onTrail);
    }

    @Test
    public void warnsWhenRidingAOneWayTrailBackwards() {
        Trail oneway = line(1, 2, 1, 44.0, 8.0, 20);
        Matcher.Match along = Matcher.match(Collections.singletonList(oneway), 44.0005, 8.0, 5.0, null);
        assertTrue(along.oneWayAlong());
        assertFalse(along.wrongWay());
        Matcher.Match back = Matcher.match(Collections.singletonList(oneway), 44.0005, 8.0, 185.0, null);
        assertTrue(back.wrongWay());
        Trail reverse = line(2, 2, -1, 44.0, 8.0, 20);
        assertTrue(Matcher.match(Collections.singletonList(reverse), 44.0005, 8.0, 5.0, null).wrongWay());
    }

    @Test
    public void cutsLongTrailsIntoMapLines() {
        Trail longTrail = line(1, 0, 0, 44.0, 8.0, 600);
        Trail unrated = line(2, -1, 0, 44.0, 8.001, 10);
        Trail farAway = line(3, 1, 0, 45.0, 8.0, 10);
        List<MapLines.Line> lines = MapLines.around(Arrays.asList(unrated, farAway, longTrail), 44.0, 8.0, 1_500, 120, null);
        assertEquals(3, lines.size());
        assertEquals("t1_0", lines.get(0).id);
        assertEquals(256, lines.get(0).lat.length);
        // Consecutive parts share their joining point so the drawn line has no gap.
        assertEquals(lines.get(0).lat[255], lines.get(1).lat[0], 0);
        assertEquals(600, 256 + 255 + lines.get(2).lat.length - 1);
        assertEquals(Trail.GREEN, lines.get(2).color);
        assertEquals(2, MapLines.around(Collections.singletonList(longTrail), 44.0, 8.0, 1_500, 2, null).size());
        // The trail being ridden is drawn even when unrated, and first.
        List<MapLines.Line> riding = MapLines.around(Arrays.asList(longTrail, unrated), 44.0, 8.0, 1_500, 120, unrated);
        assertEquals(unrated.id, riding.get(0).trailId);
        assertEquals(Trail.GRAY, riding.get(0).color);
        assertEquals(4, riding.size());
    }

    private static Trail named(long id, String name) {
        return new Trail("k" + id, id, name, 1, -1, 0, false, "path", new double[] {44, 44.001},
                new double[] {8, 8});
    }

    @Test
    public void announcesATrailOnceTheRiderStaysOnIt() {
        TrailAnnouncer announcer = new TrailAnnouncer();
        Trail a = named(1, "Aina"), b = named(2, "Bosc"), unnamed = named(3, null);
        assertNull(announcer.update(0, a));
        assertNull(announcer.update(2_000, a));
        assertEquals(a, announcer.update(4_000, a));
        assertNull(announcer.update(5_000, a));              // once
        // A moment on a neighbouring trail is GPS wobble.
        assertNull(announcer.update(6_000, b));
        assertNull(announcer.update(7_000, a));
        assertNull(announcer.update(20_000, a));
        // Another way with the same name is the same trail.
        assertNull(announcer.update(21_000, named(9, "Aina")));
        // Settling on another trail announces it; unnamed trails are never announced.
        assertNull(announcer.update(30_000, b));
        assertEquals(b, announcer.update(34_000, b));
        assertNull(announcer.update(40_000, unnamed));
        assertNull(announcer.update(50_000, unnamed));
        // Back on Bosc soon after: not again. After a long time away: again.
        assertNull(announcer.update(60_000, b));
        assertNull(announcer.update(70_000, b));
        assertNull(announcer.update(300_000, null));
        assertNull(announcer.update(301_000, b));
        assertEquals(b, announcer.update(305_000, b));
        announcer.reset();
        assertNull(announcer.update(306_000, b));
        assertEquals(b, announcer.update(310_000, b));
    }

    @Test
    public void geometryHelpers() {
        assertEquals(111, Geo.distance(44.0, 8.0, 44.001, 8.0), 1);
        assertEquals(90, Geo.bearing(44.0, 8.0, 44.0, 8.001), 0.01);
        assertEquals(170, Geo.angle(10, 200), 1e-9);
        assertEquals(0, Geo.toSegment(44.0005, 8.0, 44.0, 8.0, 44.001, 8.0), 1e-6);
    }

    @Test
    public void followsTheSunForNightColours() {
        // Finale Ligure on 14 December 2026: sunrise about 07:55 and sunset about 16:42 local time (UTC+1).
        long day = java.time.Instant.parse("2026-12-14T00:00:00Z").toEpochMilli();
        long hour = 3_600_000L;
        assertTrue(alphaext.common.FieldTheme.isNight(44.17, 8.34, day + 6 * hour));
        assertFalse(alphaext.common.FieldTheme.isNight(44.17, 8.34, day + 7 * hour + 20 * 60_000));
        assertFalse(alphaext.common.FieldTheme.isNight(44.17, 8.34, day + 12 * hour));
        assertFalse(alphaext.common.FieldTheme.isNight(44.17, 8.34, day + 15 * hour + 20 * 60_000));
        assertTrue(alphaext.common.FieldTheme.isNight(44.17, 8.34, day + 16 * hour + 10 * 60_000));
        assertEquals(22.4, alphaext.common.FieldTheme.sunElevationDegrees(44.17, 8.34, day + 11 * hour), 1.0);
    }

    @Test
    public void guessesAPositionFromTheTimeZone() {
        double[] madrid = alphaext.common.FieldTheme.guessPosition(java.util.TimeZone.getTimeZone("Europe/Madrid"));
        assertEquals(45, madrid[0], 0.01);
        assertEquals(15, madrid[1], 0.01);
        double[] sydney = alphaext.common.FieldTheme.guessPosition(java.util.TimeZone.getTimeZone("Australia/Sydney"));
        assertEquals(-35, sydney[0], 0.01);
        assertEquals(150, sydney[1], 0.01);
    }
}
