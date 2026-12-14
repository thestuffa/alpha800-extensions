package alphaext.trails;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Trail file import, with synthetic lines near Finale Ligure (no real export is checked in). */
public class TrailImportTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    /** A line as Garmin map units, from lat/lon pairs. */
    private static int[] units(double... latLon) {
        int[] u = new int[latLon.length];
        for (int i = 0; i < latLon.length; i++) u[i] = (int) Math.round(latLon[i] * (1 << 24) / 360.0);
        return u;
    }

    private static final class Line {
        final int type;
        final String label;
        final int[] units;

        Line(int type, String label, double... latLon) {
            this.type = type;
            this.label = label;
            this.units = units(latLon);
        }
    }

    /** Crosses from square 2208_417 into 2208_418 (the 8.36° line of longitude). */
    private static final Line TRAIL = new Line(0x2, "LA VOLTA DE LA SERRA (FALTA NOMBRE)",
            44.170, 8.352, 44.171, 8.358, 44.172, 8.362, 44.173, 8.366);
    private static final Line ROAD = new Line(0x7, "", 44.165, 8.345, 44.166, 8.348);
    private static final Line CONTOUR = new Line(0x21, "200", 44.165, 8.345, 44.170, 8.350);

    private TrailImport.Pack convert(File root, String description, Map<String, List<Line>> parts) throws IOException {
        return TrailImport.convert(description, new java.util.ArrayList<>(parts.keySet()), (part, sink) -> {
            for (Line line : parts.get(part)) sink.line(line.type, line.label, line.units, line.units.length / 2);
        }, "test.img", "test", root, 1_000, null);
    }

    private static Map<String, List<Line>> region() {
        Map<String, List<Line>> parts = new HashMap<>();
        parts.put("00000001", Arrays.asList(TRAIL, ROAD, CONTOUR));
        parts.put("00000002", Arrays.asList(TRAIL));   // repeated along the parts' border
        return parts;
    }

    @Test
    public void importsTrailsIntoSquaresWithTheirGradeAndName() throws IOException {
        File root = folder.newFolder("imported");
        TrailImport.Pack pack = convert(root, "Test region (Trails Only)", region());
        assertEquals(2, pack.trails);
        assertEquals(Integer.valueOf(1), pack.counts.get("intermediate"));
        assertEquals(Integer.valueOf(1), pack.counts.get("dirt roads"));
        assertEquals("Test region (Trails Only)", pack.name);

        List<TrailImport.Pack> packs = TrailImport.packs(root);
        List<Trail> west = TrailImport.trailsIn(root, packs, new Tiles.Tile(2208, 417));
        List<Trail> east = TrailImport.trailsIn(root, packs, new Tiles.Tile(2208, 418));
        Trail trail = null;
        for (Trail t : west) if (t.name != null) trail = t;
        assertEquals("La Volta de la Serra", trail.name);
        assertTrue(trail.imported());
        assertEquals(2, trail.imba);
        assertEquals(Trail.BLUE, trail.color());
        assertEquals("intermediate", trail.difficulty());
        assertEquals(2, west.size());   // the trail's west part and the road
        assertEquals(1, east.size());
        assertEquals(trail.id, east.get(0).id);
        // The two parts share the segment that crosses the border.
        assertEquals(3, trail.lat.length);
        assertEquals(8.362, trail.lon[2], 3e-5);   // Garmin units are about 2 m
        assertEquals(8.358, east.get(0).lon[0], 3e-5);

        Trail road = west.get(0).name == null ? west.get(0) : west.get(1);
        assertEquals("Road", road.label());
        assertEquals("dirt road", road.difficulty());
        assertEquals(0, TrailImport.trailsIn(root, packs, new Tiles.Tile(2300, 417)).size());
    }

    @Test
    public void aNewerFileOfTheSameRegionReplacesTheOld() throws IOException {
        File root = folder.newFolder("imported");
        convert(root, "Test region", region());
        TrailImport.Pack newer = convert(root, "Test region", region());
        convert(root, "Other region", region());
        List<TrailImport.Pack> packs = TrailImport.packs(root);
        assertEquals(2, packs.size());
        assertEquals(newer.id, packs.get(0).id);
        TrailImport.delete(root, newer.id);
        assertEquals(1, TrailImport.packs(root).size());
        assertEquals(0, TrailImport.trailsIn(root, TrailImport.packs(root), new Tiles.Tile(2208, 418)).size() - 1);
    }

    @Test(expected = IOException.class)
    public void aFileWithoutTrailsIsRefused() throws IOException {
        Map<String, List<Line>> parts = new HashMap<>();
        parts.put("00000001", Arrays.asList(CONTOUR));
        convert(folder.newFolder("imported"), "Contours", parts);
    }

    @Test
    public void readsTheImgInsideAZip() throws IOException {
        File zip = folder.newFile("export.zip");
        try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("readme.txt"));
            out.write("hello".getBytes());
            out.putNextEntry(new ZipEntry("trails/region.IMG"));
            out.write(new byte[] {1, 2, 3});
        }
        assertArrayEquals(new byte[] {1, 2, 3}, TrailImport.imgBytes(zip));
    }

    @Test
    public void cleansUpTrailNames() {
        assertEquals("Baixant de la Vella", TrailImport.niceName("BAIXANT DE LA VELLA"));
        assertEquals("Bosc d'En Llambi", TrailImport.niceName("BOSC D'EN LLAMBI (B12C3)"));
        assertEquals("", TrailImport.niceName("NO NAME"));
        assertEquals("", TrailImport.niceName("  "));
    }
}
