package alphaext.trails;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Writes a Mapsforge binary map file (format version 3) with ways only, one tile at a time, so a whole country of
 * trails never has to be in memory. Two zoom intervals: an empty one for zoom 0–11, so the far-out map reads
 * nothing, and the trails for zoom 12–21, stored in zoom-13 tiles. No Android classes, so it can be unit tested.
 */
final class MapsforgeWriter {
    /** One line. Coordinates in microdegrees; tags are indexes into the writer's tag list. */
    static final class Way {
        final int[] lat;
        final int[] lon;
        final int[] tags;
        final String name;
        final int minLat, maxLat, minLon, maxLon;

        Way(int[] lat, int[] lon, int[] tags, String name) {
            if (lat.length != lon.length || lat.length < 2) throw new IllegalArgumentException("A way needs 2 points");
            if (tags.length > 15) throw new IllegalArgumentException("At most 15 tags");
            this.lat = lat;
            this.lon = lon;
            this.tags = tags;
            this.name = name;
            int a = Integer.MAX_VALUE, b = Integer.MIN_VALUE, c = Integer.MAX_VALUE, d = Integer.MIN_VALUE;
            for (int i = 0; i < lat.length; i++) {
                a = Math.min(a, lat[i]);
                b = Math.max(b, lat[i]);
                c = Math.min(c, lon[i]);
                d = Math.max(d, lon[i]);
            }
            minLat = a;
            maxLat = b;
            minLon = c;
            maxLon = d;
        }
    }

    /** Gives the ways of each data tile; asked in order, row by row from the north, west to east in a row. */
    interface Source {
        List<Way> ways(int tileX, int tileY) throws IOException;
    }

    interface Progress {
        /** Returns false to stop. */
        boolean row(int done, int total);
    }

    static final byte DATA_BASE = 13;
    static final byte DATA_MIN = 12;
    static final byte DATA_MAX = 21;
    private static final byte EMPTY_BASE = 8;
    private static final byte EMPTY_MIN = 0;
    private static final byte EMPTY_MAX = 11;
    private static final int VERSION = 3;
    private static final int TILE_SIZE = 256;
    /** The reader limits one coordinate block to this many points. */
    static final int MAX_POINTS = 32_767;

    private MapsforgeWriter() {}

    /** The tile grid of a bounding box (microdegrees) at a zoom level, as the reader computes it. */
    static final class Grid {
        final int left, top, right, bottom;
        final byte zoom;

        Grid(int minLat, int minLon, int maxLat, int maxLon, byte zoom) {
            this.zoom = zoom;
            left = lonToTileX(minLon / 1e6, zoom);
            right = lonToTileX(maxLon / 1e6, zoom);
            top = latToTileY(maxLat / 1e6, zoom);
            bottom = latToTileY(minLat / 1e6, zoom);
        }

        int width() { return right - left + 1; }

        int height() { return bottom - top + 1; }

        long tiles() { return (long) width() * height(); }
    }

    /**
     * Writes the map. Bounds are in microdegrees and must contain every way. Returns false when progress asked to
     * stop; the file is then incomplete.
     */
    static boolean write(File file, int minLat, int minLon, int maxLat, int maxLon, List<String> tags, long created,
            Source source, Progress progress) throws IOException {
        Grid empty = new Grid(minLat, minLon, maxLat, maxLon, EMPTY_BASE);
        Grid data = new Grid(minLat, minLon, maxLat, maxLon, DATA_BASE);
        if (data.tiles() > 20_000_000) throw new IOException("Area too large");
        long emptySize = empty.tiles() * 5;
        long dataIndex = data.tiles() * 5;
        byte[] header = header(0, minLat, minLon, maxLat, maxLon, tags, created, 0, 0, 0);
        long emptyStart = header.length;
        long dataStart = emptyStart + emptySize;
        long[] offsets = new long[(int) data.tiles()];

        long written;
        try (CountingStream out = new CountingStream(new BufferedOutputStream(new FileOutputStream(file), 1 << 16))) {
            out.write(header);
            // Every tile of the empty interval points at the end of its index: no data.
            byte[] entry = index(emptySize);
            for (long i = 0; i < empty.tiles(); i++) out.write(entry);
            // Room for the data index, filled in at the end.
            byte[] zeros = new byte[8192];
            for (long left = dataIndex; left > 0; left -= zeros.length) {
                out.write(zeros, 0, (int) Math.min(zeros.length, left));
            }
            int i = 0;
            for (int y = data.top; y <= data.bottom; y++) {
                for (int x = data.left; x <= data.right; x++) {
                    offsets[i++] = out.count - dataStart;
                    List<Way> ways = source.ways(x, y);
                    if (ways != null && !ways.isEmpty()) out.write(tile(ways, x, y));
                }
                if (progress != null && !progress.row(y - data.top + 1, data.height())) return false;
            }
            written = out.count;
        }
        try (RandomAccessFile raf = new RandomAccessFile(file, "rw")) {
            raf.seek(0);
            raf.write(header(written, minLat, minLon, maxLat, maxLon, tags, created, emptyStart, dataStart,
                    written - dataStart));
            raf.seek(dataStart);
            ByteArrayOutputStream index = new ByteArrayOutputStream((int) dataIndex);
            for (long offset : offsets) index.write(index(offset));
            raf.write(index.toByteArray());
        }
        return true;
    }

    private static byte[] header(long fileSize, int minLat, int minLon, int maxLat, int maxLon, List<String> tags,
            long created, long emptyStart, long dataStart, long dataSize) throws IOException {
        Buffer rest = new Buffer();
        rest.int4(VERSION);
        rest.long8(fileSize);
        rest.long8(created);
        rest.int4(minLat);
        rest.int4(minLon);
        rest.int4(maxLat);
        rest.int4(maxLon);
        rest.short2(TILE_SIZE);
        rest.string("Mercator");
        rest.write(0); // no optional fields
        rest.short2(0); // no POI tags
        rest.short2(tags.size());
        for (String tag : tags) rest.string(tag);
        rest.write(2);
        long emptySize = new Grid(minLat, minLon, maxLat, maxLon, EMPTY_BASE).tiles() * 5;
        rest.write(EMPTY_BASE);
        rest.write(EMPTY_MIN);
        rest.write(EMPTY_MAX);
        rest.long8(emptyStart);
        rest.long8(emptySize);
        rest.write(DATA_BASE);
        rest.write(DATA_MIN);
        rest.write(DATA_MAX);
        rest.long8(dataStart);
        rest.long8(dataSize);
        Buffer all = new Buffer();
        all.write("mapsforge binary OSM".getBytes(StandardCharsets.US_ASCII));
        all.int4(rest.size());
        all.write(rest.toByteArray());
        return all.toByteArray();
    }

    /** A 5-byte index entry: no water flag, the offset in the sub-file. */
    private static byte[] index(long offset) {
        return new byte[] {(byte) (offset >>> 32), (byte) (offset >>> 24), (byte) (offset >>> 16),
                (byte) (offset >>> 8), (byte) offset};
    }

    /** One data tile: zoom table (every way from the interval's first zoom), then the ways. */
    static byte[] tile(List<Way> ways, int tileX, int tileY) throws IOException {
        double north = tileYToLat(tileY, DATA_BASE);
        double west = tileXToLon(tileX, DATA_BASE);
        Buffer body = new Buffer();
        int count = 0;
        for (Way way : ways) {
            int mask = subTiles(way, tileX, tileY);
            if (mask == 0) continue;
            body.write(way(way, mask, north, west));
            count++;
        }
        if (count == 0) return new byte[0];
        Buffer out = new Buffer();
        for (int zoom = DATA_MIN; zoom <= DATA_MAX; zoom++) {
            out.unsigned(0);
            out.unsigned(zoom == DATA_MIN ? count : 0);
        }
        out.unsigned(0); // the first way follows directly: no POIs
        out.write(body.toByteArray());
        return out.toByteArray();
    }

    private static byte[] way(Way way, int mask, double north, double west) throws IOException {
        Buffer b = new Buffer();
        b.short2(mask);
        b.write((5 << 4) | way.tags.length); // layer 0, stored as 5
        for (int tag : way.tags) b.unsigned(tag);
        b.write(way.name != null ? 0x80 : 0); // single delta encoding, one data block
        if (way.name != null) b.string(way.name);
        b.unsigned(1); // one coordinate block: a line
        b.unsigned(way.lat.length);
        b.signed((int) Math.round(way.lat[0] - north * 1e6));
        b.signed((int) Math.round(way.lon[0] - west * 1e6));
        for (int i = 1; i < way.lat.length; i++) {
            b.signed(way.lat[i] - way.lat[i - 1]);
            b.signed(way.lon[i] - way.lon[i - 1]);
        }
        Buffer out = new Buffer();
        out.unsigned(b.size());
        out.write(b.toByteArray());
        return out.toByteArray();
    }

    /**
     * Which of the tile's 16 sub-tiles (zoom + 2, row by row, top left is 0x8000) the way crosses, judged by each
     * segment's box. 0 when it misses the tile.
     */
    static int subTiles(Way way, int tileX, int tileY) {
        byte zoom = (byte) (DATA_BASE + 2);
        int x0 = tileX * 4, y0 = tileY * 4;
        int mask = 0;
        for (int i = 1; i < way.lat.length; i++) {
            double south = (Math.min(way.lat[i - 1], way.lat[i]) - 2) / 1e6;
            double northEdge = (Math.max(way.lat[i - 1], way.lat[i]) + 2) / 1e6;
            double westEdge = (Math.min(way.lon[i - 1], way.lon[i]) - 2) / 1e6;
            double east = (Math.max(way.lon[i - 1], way.lon[i]) + 2) / 1e6;
            int xa = Math.max(x0, lonToTileX(westEdge, zoom)), xb = Math.min(x0 + 3, lonToTileX(east, zoom));
            int ya = Math.max(y0, latToTileY(northEdge, zoom)), yb = Math.min(y0 + 3, latToTileY(south, zoom));
            for (int y = ya; y <= yb; y++) {
                for (int x = xa; x <= xb; x++) mask |= 0x8000 >>> ((y - y0) * 4 + (x - x0));
            }
            if (mask == 0xFFFF) break;
        }
        return mask;
    }

    // Web Mercator tile math, written the way the Mapsforge reader does it.

    static int lonToTileX(double lon, byte zoom) {
        long mapSize = (long) TILE_SIZE << zoom;
        double pixelX = Math.min(Math.max(0, (lon + 180) / 360 * mapSize), mapSize);
        return (int) Math.min(Math.max(pixelX / TILE_SIZE, 0), Math.pow(2, zoom) - 1);
    }

    static int latToTileY(double lat, byte zoom) {
        long mapSize = (long) TILE_SIZE << zoom;
        double sin = Math.sin(lat * (Math.PI / 180));
        double pixelY = (0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI)) * mapSize;
        pixelY = Math.min(Math.max(0, pixelY), mapSize);
        return (int) Math.min(Math.max(pixelY / TILE_SIZE, 0), Math.pow(2, zoom) - 1);
    }

    /** Latitude of a tile's north edge. */
    static double tileYToLat(long tileY, byte zoom) {
        long mapSize = (long) TILE_SIZE << zoom;
        double y = 0.5 - ((double) (tileY * TILE_SIZE) / mapSize);
        return 90 - 360 * Math.atan(Math.exp(-y * (2 * Math.PI))) / Math.PI;
    }

    /** Longitude of a tile's west edge. */
    static double tileXToLon(long tileX, byte zoom) {
        long mapSize = (long) TILE_SIZE << zoom;
        return 360 * (((double) (tileX * TILE_SIZE) / mapSize) - 0.5);
    }

    /** Big-endian fields and Mapsforge's variable-length numbers. */
    static final class Buffer extends ByteArrayOutputStream {
        void int4(int v) {
            write(v >>> 24);
            write(v >>> 16);
            write(v >>> 8);
            write(v);
        }

        void long8(long v) {
            int4((int) (v >>> 32));
            int4((int) v);
        }

        void short2(int v) {
            write(v >>> 8);
            write(v);
        }

        void unsigned(int v) {
            while ((v & ~0x7F) != 0) {
                write((v & 0x7F) | 0x80);
                v >>>= 7;
            }
            write(v);
        }

        void signed(int v) {
            boolean negative = v < 0;
            int m = Math.abs(v);
            while (m > 0x3F) {
                write((m & 0x7F) | 0x80);
                m >>>= 7;
            }
            write(m | (negative ? 0x40 : 0));
        }

        void string(String s) throws IOException {
            byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
            unsigned(bytes.length);
            write(bytes);
        }
    }

    private static final class CountingStream extends OutputStream {
        private final OutputStream out;
        long count;

        CountingStream(OutputStream out) { this.out = out; }

        @Override
        public void write(int b) throws IOException {
            out.write(b);
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len);
            count += len;
        }

        @Override
        public void close() throws IOException { out.close(); }
    }
}
