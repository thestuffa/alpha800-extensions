package alphaext.trails;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The static trail tiles built by trail-tiles/build_tiles.py: a 0.02° grid (about 2.2 × 1.6 km in Spain), one JSON
 * file per square that has trails, and a coverage list of the 0.25° cells that were built.
 */
final class Tiles {
    /** Where the tiles are published (set in build.gradle.kts); v1 matches the tile format version. */
    static final String BASE_URL = BuildConfig.TILES_URL;
    static final double DEGREES = 0.02;
    static final double CELL_DEGREES = 0.25;

    /** One square of the grid. */
    static final class Tile {
        final int row;
        final int column;

        Tile(int row, int column) {
            this.row = row;
            this.column = column;
        }

        static Tile at(double lat, double lon) {
            return new Tile((int) Math.floor(lat / DEGREES), (int) Math.floor(lon / DEGREES));
        }

        double south() { return row * DEGREES; }
        double west() { return column * DEGREES; }
        double north() { return (row + 1) * DEGREES; }
        double east() { return (column + 1) * DEGREES; }

        /** The coverage cell this square lies in, as listed in coverage.json. */
        long cell() {
            return cellKey((int) Math.floor(south() / CELL_DEGREES + 1e-9),
                    (int) Math.floor(west() / CELL_DEGREES + 1e-9));
        }

        /** Distance in meters from a point to the nearest edge of this square; 0 inside. */
        double distanceMeters(double lat, double lon) {
            double dLat = lat < south() ? south() - lat : lat > north() ? lat - north() : 0;
            double dLon = lon < west() ? west() - lon : lon > east() ? lon - east() : 0;
            return Math.hypot(dLat * Geo.METERS_PER_DEGREE_LAT, dLon * Geo.metersPerDegreeLon(lat));
        }

        String key() { return row + "_" + column; }

        String url() { return BASE_URL + row + "/" + column + ".json"; }

        @Override public boolean equals(Object o) {
            return o instanceof Tile && ((Tile) o).row == row && ((Tile) o).column == column;
        }

        @Override public int hashCode() { return row * 1_000_003 + column; }

        @Override public String toString() { return key(); }
    }

    private Tiles() {}

    /** The square named "row_column", maybe with a file extension; null for other names. */
    static Tile squareOf(String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(-?\\d+)_(-?\\d+)(\\.\\w+)?").matcher(name);
        if (!m.matches()) return null;
        try {
            return new Tile(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static long cellKey(int lat, int lon) { return ((long) lat << 32) ^ (lon & 0xFFFFFFFFL); }

    /** Squares that come within radius meters of a point, nearest first. */
    static List<Tile> around(double lat, double lon, double radius) {
        double dLat = radius / Geo.METERS_PER_DEGREE_LAT;
        double dLon = radius / Geo.metersPerDegreeLon(lat);
        Tile low = Tile.at(lat - dLat, lon - dLon);
        Tile high = Tile.at(lat + dLat, lon + dLon);
        List<Tile> tiles = new ArrayList<>();
        for (int r = low.row; r <= high.row; r++) {
            for (int c = low.column; c <= high.column; c++) {
                Tile tile = new Tile(r, c);
                if (tile.distanceMeters(lat, lon) <= radius) tiles.add(tile);
            }
        }
        tiles.sort((a, b) -> Double.compare(a.distanceMeters(lat, lon), b.distanceMeters(lat, lon)));
        return tiles;
    }

    /** Squares within margin meters of a route, in route order, at most limit of them. */
    static List<Tile> along(double[] lat, double[] lon, double margin, int limit) {
        Set<Tile> tiles = new LinkedHashSet<>();
        for (int i = 0; i < lat.length && tiles.size() < limit; i++) {
            int steps = 1;
            if (i > 0) steps = Math.max(1, (int) Math.ceil(Geo.distance(lat[i - 1], lon[i - 1], lat[i], lon[i]) / 150));
            for (int s = 1; s <= steps; s++) {
                double t = (double) s / steps;
                double a = i == 0 ? lat[0] : lat[i - 1] + (lat[i] - lat[i - 1]) * t;
                double b = i == 0 ? lon[0] : lon[i - 1] + (lon[i] - lon[i - 1]) * t;
                for (Tile tile : around(a, b, margin)) {
                    if (tiles.size() < limit) tiles.add(tile);
                }
            }
        }
        return new ArrayList<>(tiles);
    }

    /** Parses a tile file. Each entry becomes one Trail; a way split across squares keeps its OSM id. */
    @SuppressWarnings("unchecked")
    static List<Trail> parse(Tile tile, String body) {
        Map<String, Object> root = (Map<String, Object>) Json.parse(body);
        if (!Double.valueOf(1).equals(root.get("v"))) throw new IllegalArgumentException("Unknown tile version");
        List<Trail> trails = new ArrayList<>();
        Object ways = root.get("w");
        if (!(ways instanceof List)) return trails;
        int index = 0;
        for (Object item : (List<Object>) ways) {
            Map<String, Object> way = (Map<String, Object>) item;
            List<Object> p = (List<Object>) way.get("p");
            int n = p.size() / 2;
            if (n < 2) continue;
            double[] lat = new double[n], lon = new double[n];
            long a = 0, b = 0;
            for (int i = 0; i < n; i++) {
                a += ((Double) p.get(2 * i)).longValue();
                b += ((Double) p.get(2 * i + 1)).longValue();
                lat[i] = a / 1e6;
                lon[i] = b / 1e6;
            }
            long id = ((Double) way.get("i")).longValue();
            Object name = way.get("n");
            trails.add(new Trail("t" + tile.key() + "_" + index++, id, name instanceof String ? (String) name : null,
                    integer(way.get("s"), -1), integer(way.get("m"), -1), integer(way.get("o"), 0),
                    integer(way.get("x"), 0) == 1, (String) way.get("h"), lat, lon));
        }
        return trails;
    }

    /** The covered cells from coverage.json. */
    @SuppressWarnings("unchecked")
    static Set<Long> coverage(String body) {
        Map<String, Object> root = (Map<String, Object>) Json.parse(body);
        if (!Double.valueOf(CELL_DEGREES).equals(root.get("cellDegrees"))) {
            throw new IllegalArgumentException("Unexpected coverage cell size");
        }
        Set<Long> cells = new java.util.HashSet<>();
        for (Object cell : (List<Object>) root.get("cells")) {
            List<Object> pair = (List<Object>) cell;
            cells.add(cellKey(((Double) pair.get(0)).intValue(), ((Double) pair.get(1)).intValue()));
        }
        return cells;
    }

    private static int integer(Object value, int fallback) {
        return value instanceof Double ? ((Double) value).intValue() : fallback;
    }
}
