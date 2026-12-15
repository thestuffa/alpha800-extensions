package alphaext.trails;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Turns trail squares into a Mapsforge overlay, one row of map tiles at a time: only the squares around the current
 * row are loaded, so a whole country fits in a phone's memory. Graded trails only, as on the live map. No Android
 * classes, so it can be unit tested.
 */
final class LayerBuilder {
    interface Loader {
        List<Trail> load(Tiles.Tile square) throws IOException;
    }

    /** What the overlay was made of. */
    static final class Result {
        int trails;
        int squares;
        boolean stopped;
    }

    /** Way tags, in the order of the colour constants below; the theme matches on them. */
    static final List<String> TAGS = Arrays.asList("trail=green", "trail=blue", "trail=red", "trail=black",
            "trail=purple", "trail=gray", "oneway=yes");
    private static final int ONEWAY = 6;
    /** Trail pieces may stick out of their square by a few points. */
    private static final double MARGIN = 0.002;

    private LayerBuilder() {}

    static int colorTag(int color) {
        switch (color) {
            case Trail.GREEN: return 0;
            case Trail.BLUE: return 1;
            case Trail.RED: return 2;
            case Trail.BLACK: return 3;
            case Trail.PURPLE: return 4;
            default: return 5;
        }
    }

    /** The lines of one trail, or none when it isn't drawn. A trail ridden against its drawing direction is turned. */
    static List<MapsforgeWriter.Way> ways(Trail trail) {
        List<MapsforgeWriter.Way> out = new ArrayList<>(1);
        if (!trail.graded() || trail.lat.length < 2) return out;
        int n = trail.lat.length;
        int[] lat = new int[n], lon = new int[n];
        for (int i = 0; i < n; i++) {
            int j = trail.oneway < 0 ? n - 1 - i : i;
            lat[i] = (int) Math.round(trail.lat[j] * 1e6);
            lon[i] = (int) Math.round(trail.lon[j] * 1e6);
        }
        int[] tags = trail.oneway != 0 ? new int[] {colorTag(trail.color()), ONEWAY}
                : new int[] {colorTag(trail.color())};
        int step = MapsforgeWriter.MAX_POINTS - 1;
        for (int start = 0; start < n - 1; start += step) {
            int end = Math.min(n, start + step + 1);
            out.add(new MapsforgeWriter.Way(Arrays.copyOfRange(lat, start, end), Arrays.copyOfRange(lon, start, end),
                    tags, trail.name));
        }
        return out;
    }

    /** Writes the overlay for these squares. Returns null when there is nothing to draw. */
    static Result build(File out, List<Tiles.Tile> squares, Loader loader, long now, MapsforgeWriter.Progress progress)
            throws IOException {
        if (squares.isEmpty()) return null;
        TreeMap<Integer, List<Tiles.Tile>> rows = new TreeMap<>();
        int minRow = Integer.MAX_VALUE, maxRow = Integer.MIN_VALUE, minCol = Integer.MAX_VALUE,
                maxCol = Integer.MIN_VALUE;
        for (Tiles.Tile s : squares) {
            rows.computeIfAbsent(s.row, r -> new ArrayList<>()).add(s);
            minRow = Math.min(minRow, s.row);
            maxRow = Math.max(maxRow, s.row);
            minCol = Math.min(minCol, s.column);
            maxCol = Math.max(maxCol, s.column);
        }
        int minLat = micro(minRow * Tiles.DEGREES - MARGIN), maxLat = micro((maxRow + 1) * Tiles.DEGREES + MARGIN);
        int minLon = micro(minCol * Tiles.DEGREES - MARGIN), maxLon = micro((maxCol + 1) * Tiles.DEGREES + MARGIN);
        Result result = new Result();
        result.squares = squares.size();
        java.util.Set<Long> ids = new java.util.HashSet<>();

        // Squares loaded for the current band of rows, keyed by row, then by column.
        Map<Integer, Map<Integer, List<MapsforgeWriter.Way>>> band = new HashMap<>();
        double[] bandFor = {Double.NaN};
        MapsforgeWriter.Source source = (x, y) -> {
            double north = MapsforgeWriter.tileYToLat(y, MapsforgeWriter.DATA_BASE);
            double south = MapsforgeWriter.tileYToLat(y + 1, MapsforgeWriter.DATA_BASE);
            int top = (int) Math.floor((north + MARGIN) / Tiles.DEGREES);
            int bottom = (int) Math.floor((south - MARGIN) / Tiles.DEGREES);
            if (bandFor[0] != north) {
                bandFor[0] = north;
                // Rows are written from the north: drop squares above this band, load the new ones.
                for (Iterator<Integer> it = band.keySet().iterator(); it.hasNext(); ) {
                    if (it.next() > top) it.remove();
                }
                for (int r = bottom; r <= top; r++) {
                    if (band.containsKey(r)) continue;
                    Map<Integer, List<MapsforgeWriter.Way>> row = new HashMap<>();
                    List<Tiles.Tile> list = rows.get(r);
                    if (list != null) {
                        for (Tiles.Tile square : list) {
                            List<MapsforgeWriter.Way> ways = new ArrayList<>();
                            for (Trail trail : loader.load(square)) {
                                List<MapsforgeWriter.Way> lines = ways(trail);
                                if (!lines.isEmpty() && ids.add(trail.id)) result.trails++;
                                ways.addAll(lines);
                            }
                            if (!ways.isEmpty()) row.put(square.column, ways);
                        }
                    }
                    band.put(r, row);
                }
            }
            double west = MapsforgeWriter.tileXToLon(x, MapsforgeWriter.DATA_BASE);
            double east = MapsforgeWriter.tileXToLon(x + 1, MapsforgeWriter.DATA_BASE);
            int left = (int) Math.floor((west - MARGIN) / Tiles.DEGREES);
            int right = (int) Math.floor((east + MARGIN) / Tiles.DEGREES);
            int n = micro(north + MARGIN / 4), s = micro(south - MARGIN / 4);
            int w = micro(west - MARGIN / 4), e = micro(east + MARGIN / 4);
            List<MapsforgeWriter.Way> found = null;
            for (int r = bottom; r <= top; r++) {
                Map<Integer, List<MapsforgeWriter.Way>> row = band.get(r);
                if (row == null || row.isEmpty()) continue;
                for (int c = left; c <= right; c++) {
                    List<MapsforgeWriter.Way> ways = row.get(c);
                    if (ways == null) continue;
                    for (MapsforgeWriter.Way way : ways) {
                        if (way.maxLat < s || way.minLat > n || way.maxLon < w || way.minLon > e) continue;
                        if (found == null) found = new ArrayList<>();
                        found.add(way);
                    }
                }
            }
            return found;
        };
        boolean done = MapsforgeWriter.write(out, minLat, minLon, maxLat, maxLon, TAGS, now, source, progress);
        result.stopped = !done;
        return result;
    }

    private static int micro(double degrees) { return (int) Math.round(degrees * 1e6); }
}
