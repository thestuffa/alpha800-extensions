package alphaext.trails;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

/** Reads the written file back the way the Mapsforge reader does (MapFile / MapFileHeader / ReadBuffer). */
public class MapsforgeWriterTest {
    private static final List<String> TAGS = Arrays.asList("trail=blue", "oneway=yes");

    /** A cursor over the file with the reader's number formats. */
    private static final class Reader {
        final byte[] b;
        int pos;

        Reader(byte[] b, int pos) {
            this.b = b;
            this.pos = pos;
        }

        int u8() { return b[pos++] & 0xFF; }
        int s16() { return (u8() << 8) | u8(); }
        int s32() { return (u8() << 24) | (u8() << 16) | (u8() << 8) | u8(); }
        long s64() { return ((long) s32() << 32) | (s32() & 0xFFFFFFFFL); }
        long s40() { return ((long) u8() << 32) | ((long) u8() << 24) | (u8() << 16) | (u8() << 8) | u8(); }

        int unsigned() {
            int value = 0, shift = 0;
            while ((b[pos] & 0x80) != 0) {
                value |= (b[pos++] & 0x7F) << shift;
                shift += 7;
            }
            return value | (b[pos++] << shift);
        }

        int signed() {
            int value = 0, shift = 0;
            while ((b[pos] & 0x80) != 0) {
                value |= (b[pos++] & 0x7F) << shift;
                shift += 7;
            }
            boolean negative = (b[pos] & 0x40) != 0;
            value |= (b[pos++] & 0x3F) << shift;
            return negative ? -value : value;
        }

        String string() {
            int n = unsigned();
            String s = new String(b, pos, n, StandardCharsets.UTF_8);
            pos += n;
            return s;
        }
    }

    private static final class SubFile {
        int base, min, max;
        long start, size;
    }

    private static MapsforgeWriter.Way way(String name, double... latLon) {
        int[] lat = new int[latLon.length / 2], lon = new int[latLon.length / 2];
        for (int i = 0; i < lat.length; i++) {
            lat[i] = (int) Math.round(latLon[2 * i] * 1e6);
            lon[i] = (int) Math.round(latLon[2 * i + 1] * 1e6);
        }
        return new MapsforgeWriter.Way(lat, lon, new int[] {0, 1}, name);
    }

    @Test
    public void numbersRoundTrip() {
        int[] values = {0, 1, -1, 63, 64, -63, -64, 8191, 8192, -100_000, 2_000_000, -2_000_000};
        MapsforgeWriter.Buffer out = new MapsforgeWriter.Buffer();
        for (int v : values) out.signed(v);
        for (int v : values) out.unsigned(Math.abs(v));
        Reader in = new Reader(out.toByteArray(), 0);
        for (int v : values) assertEquals(v, in.signed());
        for (int v : values) assertEquals(Math.abs(v), in.unsigned());
    }

    @Test
    public void wayReadsBack() throws IOException {
        // A west-of-Greenwich trail, so longitudes and offsets are negative.
        MapsforgeWriter.Way trail = way("Ridge Line", 44.181, -0.512, 44.1815, -0.5112, 44.1822, -0.5101);
        int minLat = 44_170_000, minLon = -520_000, maxLat = 44_190_000, maxLon = -500_000;
        File file = File.createTempFile("trails", ".map");
        try {
            MapsforgeWriter.Grid grid = new MapsforgeWriter.Grid(minLat, minLon, maxLat, maxLon,
                    MapsforgeWriter.DATA_BASE);
            int wayX = MapsforgeWriter.lonToTileX(-0.511, MapsforgeWriter.DATA_BASE);
            int wayY = MapsforgeWriter.latToTileY(44.1815, MapsforgeWriter.DATA_BASE);
            assertTrue(MapsforgeWriter.write(file, minLat, minLon, maxLat, maxLon, TAGS, 1_800_000_000_000L,
                    (x, y) -> x == wayX && y == wayY ? Collections.singletonList(trail) : null, null));
            byte[] bytes = Files.readAllBytes(file.toPath());

            Reader r = new Reader(bytes, 0);
            assertEquals("mapsforge binary OSM", new String(bytes, 0, 20, StandardCharsets.US_ASCII));
            r.pos = 20;
            int headerSize = r.s32();
            int headerEnd = 24 + headerSize;
            assertTrue(headerSize >= 70);
            assertEquals(3, r.s32());
            assertEquals(bytes.length, r.s64());
            assertEquals(1_800_000_000_000L, r.s64());
            assertArrayEquals(new int[] {minLat, minLon, maxLat, maxLon}, new int[] {r.s32(), r.s32(), r.s32(), r.s32()});
            assertEquals(256, r.s16());
            assertEquals("Mercator", r.string());
            assertEquals(0, r.u8());
            assertEquals(0, r.s16());
            assertEquals(2, r.s16());
            assertEquals("trail=blue", r.string());
            assertEquals("oneway=yes", r.string());
            int count = r.u8();
            assertEquals(2, count);
            List<SubFile> subs = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                SubFile s = new SubFile();
                s.base = r.u8();
                s.min = r.u8();
                s.max = r.u8();
                s.start = r.s64();
                s.size = r.s64();
                assertTrue(s.start >= headerEnd && s.start + s.size <= bytes.length && s.size >= 1);
                subs.add(s);
            }
            assertEquals(headerEnd, r.pos);
            SubFile empty = subs.get(0), data = subs.get(1);
            assertEquals(0, empty.min);
            assertEquals(11, empty.max);
            assertEquals(data.start, empty.start + empty.size);
            assertEquals(bytes.length, data.start + data.size);
            assertEquals(MapsforgeWriter.DATA_BASE, data.base);

            // Index: only the way's tile has bytes.
            long tiles = grid.tiles();
            int block = (wayY - grid.top) * grid.width() + (wayX - grid.left);
            Reader index = new Reader(bytes, (int) data.start);
            long[] pointers = new long[(int) tiles];
            for (int i = 0; i < tiles; i++) pointers[i] = index.s40();
            assertEquals(tiles * 5, pointers[0]);
            for (int i = 0; i < tiles; i++) {
                long next = i + 1 == tiles ? data.size : pointers[i + 1];
                assertEquals(i == block, next - pointers[i] > 0);
            }

            Reader t = new Reader(bytes, (int) (data.start + pointers[block]));
            int[] ways = new int[data.max - data.min + 1];
            for (int z = 0; z < ways.length; z++) {
                assertEquals(0, t.unsigned());
                ways[z] = t.unsigned();
            }
            assertEquals(1, ways[0]);
            int firstWay = t.unsigned();
            t.pos += firstWay;
            int size = t.unsigned();
            int end = t.pos + size;
            int mask = t.s16();
            assertTrue(mask != 0);
            assertEquals(mask, MapsforgeWriter.subTiles(trail, wayX, wayY));
            int special = t.u8();
            assertEquals(5, special >>> 4);
            assertEquals(2, special & 0x0F);
            assertEquals(0, t.unsigned());
            assertEquals(1, t.unsigned());
            int flags = t.u8();
            assertEquals(0x80, flags);
            assertEquals("Ridge Line", t.string());
            assertEquals(1, t.unsigned());
            int n = t.unsigned();
            assertEquals(3, n);
            double lat = MapsforgeWriter.tileYToLat(wayY, MapsforgeWriter.DATA_BASE);
            double lon = MapsforgeWriter.tileXToLon(wayX, MapsforgeWriter.DATA_BASE);
            for (int i = 0; i < n; i++) {
                lat += t.signed() / 1e6;
                lon += t.signed() / 1e6;
                assertEquals(trail.lat[i] / 1e6, lat, 1e-6);
                assertEquals(trail.lon[i] / 1e6, lon, 1e-6);
            }
            assertEquals(end, t.pos);
        } finally {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    @Test
    public void subTilesFollowTheWay() {
        byte z = MapsforgeWriter.DATA_BASE;
        int x = 4000, y = 3000;
        double north = MapsforgeWriter.tileYToLat(y, z), south = MapsforgeWriter.tileYToLat(y + 1, z);
        double west = MapsforgeWriter.tileXToLon(x, z), east = MapsforgeWriter.tileXToLon(x + 1, z);
        double h = north - south, w = east - west;
        // Along the top edge, inside the first row of sub-tiles: the four top bits.
        MapsforgeWriter.Way top = way(null, north - h * 0.1, west + w * 0.05, north - h * 0.1, east - w * 0.05);
        assertEquals(0xF000, MapsforgeWriter.subTiles(top, x, y));
        // A short piece in the bottom right sub-tile.
        MapsforgeWriter.Way corner = way(null, south + h * 0.05, east - w * 0.1, south + h * 0.1, east - w * 0.05);
        assertEquals(0x0001, MapsforgeWriter.subTiles(corner, x, y));
        // Elsewhere: nothing.
        MapsforgeWriter.Way away = way(null, north + h, west, north + h, east);
        assertEquals(0, MapsforgeWriter.subTiles(away, x, y));
    }

    @Test
    public void tileMathRoundTrips() {
        byte z = 13;
        int y = MapsforgeWriter.latToTileY(44.2, z), x = MapsforgeWriter.lonToTileX(8.3, z);
        assertTrue(MapsforgeWriter.tileYToLat(y, z) >= 44.2 && MapsforgeWriter.tileYToLat(y + 1, z) < 44.2);
        assertTrue(MapsforgeWriter.tileXToLon(x, z) <= 8.3 && MapsforgeWriter.tileXToLon(x + 1, z) > 8.3);
    }
}
