package alphaext.climbs;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import org.junit.Test;

public class RoadTileTest {
    /** Written by build_roads.encode_tile, so the two sides agree on the format. */
    static byte[] golden() throws IOException {
        try (InputStream in = RoadTileTest.class.getResourceAsStream("/golden.bin")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[256];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return out.toByteArray();
        }
    }

    @Test
    public void decodesWhatThePythonBuilderWrites() throws IOException {
        List<RoadTile.Piece> pieces = RoadTile.decode(golden());
        assertEquals(2, pieces.size());
        RoadTile.Piece track = pieces.get(0);
        assertEquals(RoadTile.TRACK, track.cls);
        assertArrayEquals(new int[] {4_000_500, 4_000_480, 4_000_400}, track.lat);
        assertArrayEquals(new int[] {201_000, 201_050, 200_990}, track.lon);
        assertArrayEquals(new int[] {812, 815, 790}, track.ele);
        RoadTile.Piece road = pieces.get(1);
        assertEquals(RoadTile.MAIN, road.cls);
        assertArrayEquals(new int[] {-3_300_000, -3_300_010}, road.lat);
        assertArrayEquals(new int[] {-7_000_000, -7_000_020}, road.lon);
        assertArrayEquals(new int[] {-2, 0}, road.ele);
        assertEquals(40.005, track.latitude(0), 1e-9);
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesOtherFiles() {
        RoadTile.decode("<html>".getBytes());
    }

    @Test(expected = IllegalArgumentException.class)
    public void refusesTruncatedTiles() throws IOException {
        byte[] data = golden();
        byte[] cut = new byte[data.length - 3];
        System.arraycopy(data, 0, cut, 0, cut.length);
        RoadTile.decode(cut);
    }

    @Test
    public void squaresOfPoints() {
        assertArrayEquals(new int[] {2000, 100}, RoadTile.tileOf(40.005, 2.01));
        assertArrayEquals(new int[] {-166, -351}, RoadTile.tileOf(-3.31, -7.01));
    }
}
