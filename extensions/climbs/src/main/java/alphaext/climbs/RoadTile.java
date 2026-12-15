package alphaext.climbs;

import java.util.ArrayList;
import java.util.List;

/**
 * One square of the road tiles built by trail-tiles/build_roads.py: pieces of rideable ways between junctions, with
 * elevation. See that script for the format.
 */
final class RoadTile {
    /** Coordinates are stored in 1e-5 degrees. */
    static final double SCALE = 100_000;
    static final double DEGREES = 0.02;
    /** Units per square side. */
    static final int SIZE = 2_000;

    /** 0 main road, 1 minor road, 2 track, 3 path. */
    static final int MAIN = 0;
    static final int MINOR = 1;
    static final int TRACK = 2;
    static final int PATH = 3;

    static final class Piece {
        final int cls;
        final int[] lat;
        final int[] lon;
        final int[] ele;

        Piece(int cls, int[] lat, int[] lon, int[] ele) {
            this.cls = cls;
            this.lat = lat;
            this.lon = lon;
            this.ele = ele;
        }

        int size() { return lat.length; }

        double latitude(int i) { return lat[i] / SCALE; }

        double longitude(int i) { return lon[i] / SCALE; }
    }

    private RoadTile() {}

    /** Throws IllegalArgumentException for anything that isn't a version 1 tile. */
    static List<Piece> decode(byte[] data) {
        if (data.length < 3 || data[0] != 'R' || data[1] != 'T') throw new IllegalArgumentException("Not a road tile");
        int[] pos = {2};
        if (varint(data, pos) != 1) throw new IllegalArgumentException("Unknown road tile version");
        List<Piece> pieces = new ArrayList<>();
        while (pos[0] < data.length) {
            int cls = (int) varint(data, pos);
            int n = (int) varint(data, pos);
            if (n < 0 || n > data.length) throw new IllegalArgumentException("Bad piece size");
            int[] lat = new int[n], lon = new int[n], ele = new int[n];
            long a = 0, b = 0, c = 0;
            for (int i = 0; i < n; i++) {
                a += unzigzag(varint(data, pos));
                b += unzigzag(varint(data, pos));
                c += unzigzag(varint(data, pos));
                lat[i] = (int) a;
                lon[i] = (int) b;
                ele[i] = (int) c;
            }
            pieces.add(new Piece(cls, lat, lon, ele));
        }
        return pieces;
    }

    private static long varint(byte[] data, int[] pos) {
        long value = 0;
        int shift = 0;
        while (true) {
            if (pos[0] >= data.length) throw new IllegalArgumentException("Truncated road tile");
            int b = data[pos[0]++] & 0xFF;
            value |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return value;
            shift += 7;
            if (shift > 63) throw new IllegalArgumentException("Bad varint");
        }
    }

    private static long unzigzag(long z) {
        return (z >>> 1) ^ -(z & 1);
    }

    /** The square containing a point, as {row, column}. */
    static int[] tileOf(double lat, double lon) {
        return new int[] {(int) Math.floor(lat / DEGREES), (int) Math.floor(lon / DEGREES)};
    }

    static long key(int row, int column) {
        return ((long) row << 32) ^ (column & 0xFFFFFFFFL);
    }
}
