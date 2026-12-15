package alphaext.trails;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Trail files the rider imports: a "trails only" Garmin IMG export (or a .zip holding one) is converted into the same
 * 0.02° squares as the OpenStreetMap tiles, one folder per file ("pack"). No Android classes, so it can be unit
 * tested.
 */
final class TrailImport {
    interface Progress {
        void step(String text);
    }

    /** One imported file. */
    static final class Pack {
        final String id;
        final String name;
        final String description;
        final String source;
        final int trails;
        final int squares;
        final long importedAt;
        final double minLat, minLon, maxLat, maxLon;
        final Map<String, Integer> counts;

        Pack(String id, String name, String description, String source, int trails, int squares, long importedAt,
                double minLat, double minLon, double maxLat, double maxLon, Map<String, Integer> counts) {
            this.id = id;
            this.name = name;
            this.description = description;
            this.source = source;
            this.trails = trails;
            this.squares = squares;
            this.importedAt = importedAt;
            this.minLat = minLat;
            this.minLon = minLon;
            this.maxLat = maxLat;
            this.maxLon = maxLon;
            this.counts = counts;
        }

        int number() { return Integer.parseInt(id.substring(1)); }
    }

    /** Larger files are full maps, not trail exports, and don't fit in memory. */
    static final long MAX_BYTES = 120L * 1024 * 1024;
    private static final String INFO = "info.json";
    private static final String DATA = "trails.dat";
    private static final String INDEX = "trails.idx";
    private static final int INDEX_VERSION = 1;

    /**
     * Garmin line types in trail exports: difficulty (mtb:scale:imba-like, -1 for none) and the kind of way. Easy
     * green, intermediate blue, difficult black, extreme (downhill / pro lines) double black.
     */
    private static final Map<Integer, Object[]> TYPES = new HashMap<>();
    static {
        TYPES.put(0x5, new Object[] {1, "path", "easy"});
        TYPES.put(0x2, new Object[] {2, "path", "intermediate"});
        TYPES.put(0x3, new Object[] {3, "path", "difficult"});
        TYPES.put(0x4, new Object[] {4, "path", "extreme"});
        TYPES.put(0x6, new Object[] {-1, "cycleway", "bike paths"});
        TYPES.put(0x7, new Object[] {-1, "track", "dirt roads"});
        TYPES.put(0x20, new Object[] {-1, "path", "other"});
    }

    private TrailImport() {}

    /** The IMG bytes of a file: the file itself, or the first .img inside a .zip. */
    static byte[] imgBytes(File file) throws IOException {
        if (file.length() > MAX_BYTES && !isZip(file)) throw new IOException(tooLarge());
        if (!isZip(file)) return Files.readAllBytes(file.toPath());
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(file))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.isDirectory() || !entry.getName().toLowerCase(Locale.ROOT).endsWith(".img")) continue;
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[65536];
                for (int n; (n = zip.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    if (out.size() > MAX_BYTES) throw new IOException(tooLarge());
                }
                return out.toByteArray();
            }
        }
        throw new IOException("The .zip has no .img file inside");
    }

    private static String tooLarge() {
        return "File too large: over " + MAX_BYTES / 1024 / 1024 + " MB. Use the \"trails only\" export, not the full map.";
    }

    private static boolean isZip(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            return in.read() == 'P' && in.read() == 'K';
        }
    }

    /** The imported packs, oldest first. Unreadable folders are skipped. */
    @SuppressWarnings("unchecked")
    static List<Pack> packs(File root) {
        List<Pack> packs = new ArrayList<>();
        File[] dirs = root.listFiles(f -> f.isDirectory() && f.getName().matches("p\\d+"));
        if (dirs == null) return packs;
        for (File dir : dirs) {
            try {
                Map<String, Object> info = (Map<String, Object>) Json.parse(
                        new String(Files.readAllBytes(new File(dir, INFO).toPath()), StandardCharsets.UTF_8));
                Map<String, Integer> counts = new LinkedHashMap<>();
                Object c = info.get("counts");
                if (c instanceof Map) {
                    for (Map.Entry<String, Object> e : ((Map<String, Object>) c).entrySet()) {
                        counts.put(e.getKey(), ((Double) e.getValue()).intValue());
                    }
                }
                packs.add(new Pack(dir.getName(), (String) info.get("name"), (String) info.get("description"),
                        (String) info.get("source"), num(info, "trails").intValue(), num(info, "squares").intValue(),
                        num(info, "importedAt").longValue(), num(info, "minLat"), num(info, "minLon"),
                        num(info, "maxLat"), num(info, "maxLon"), counts));
            } catch (IOException | RuntimeException e) {
                // A half-written or foreign folder: ignore it.
            }
        }
        packs.sort((a, b) -> Integer.compare(a.number(), b.number()));
        return packs;
    }

    private static Double num(Map<String, Object> info, String key) {
        Object v = info.get(key);
        return v instanceof Double ? (Double) v : 0.0;
    }

    static void delete(File root, String id) {
        if (!id.matches("p\\d+")) return;
        Index.forget(new File(root, id));
        deleteTree(new File(root, id));
    }

    /** The imported trails in one square, from every pack. */
    static List<Trail> trailsIn(File root, List<Pack> packs, Tiles.Tile tile) {
        List<Trail> trails = new ArrayList<>();
        for (Pack pack : packs) {
            if (tile.north() < pack.minLat || tile.south() > pack.maxLat || tile.east() < pack.minLon
                    || tile.west() > pack.maxLon) {
                continue;
            }
            try {
                String body = Index.of(new File(root, pack.id)).read(tile);
                if (body == null) continue;
                for (Trail t : Tiles.parse(tile, body)) {
                    // Keys must differ from the OpenStreetMap square's and from other packs'.
                    trails.add(new Trail(pack.id + t.key, t.id, t.name, t.scale, t.imba, t.oneway, t.noBikes,
                            t.highway, t.lat, t.lon));
                }
            } catch (IOException | RuntimeException e) {
                // Skip a damaged square.
            }
        }
        return trails;
    }

    /** A pack's square index: where each square's compressed JSON lies in trails.dat. Cached per folder. */
    static final class Index {
        private static final Map<String, Index> CACHE = new HashMap<>();
        final File data;
        final long[] keys;
        final long[] offsets;
        final int[] lengths;

        private Index(File dir) throws IOException {
            data = new File(dir, DATA);
            try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(
                    new FileInputStream(new File(dir, INDEX))))) {
                if (in.readInt() != INDEX_VERSION) throw new IOException("Unknown index version");
                int n = in.readInt();
                keys = new long[n];
                offsets = new long[n];
                lengths = new int[n];
                for (int i = 0; i < n; i++) {
                    keys[i] = key(in.readInt(), in.readInt());
                    offsets[i] = in.readLong();
                    lengths[i] = in.readInt();
                }
            }
        }

        static synchronized Index of(File dir) throws IOException {
            Index index = CACHE.get(dir.getPath());
            if (index == null) {
                index = new Index(dir);
                CACHE.put(dir.getPath(), index);
            }
            return index;
        }

        static synchronized void forget(File dir) { CACHE.remove(dir.getPath()); }

        boolean contains(Tiles.Tile tile) { return Arrays.binarySearch(keys, key(tile.row, tile.column)) >= 0; }

        /** The square's JSON, or null when the pack has no trails there. */
        String read(Tiles.Tile tile) throws IOException {
            int i = Arrays.binarySearch(keys, key(tile.row, tile.column));
            if (i < 0) return null;
            byte[] packed = new byte[lengths[i]];
            try (java.io.RandomAccessFile file = new java.io.RandomAccessFile(data, "r")) {
                file.seek(offsets[i]);
                file.readFully(packed);
            }
            java.util.zip.Inflater inflater = new java.util.zip.Inflater();
            inflater.setInput(packed);
            ByteArrayOutputStream out = new ByteArrayOutputStream(packed.length * 4);
            byte[] buf = new byte[16384];
            try {
                while (!inflater.finished()) {
                    int n = inflater.inflate(buf);
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break;
                    out.write(buf, 0, n);
                }
            } catch (java.util.zip.DataFormatException e) {
                throw new IOException("Damaged square " + tile);
            } finally {
                inflater.end();
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** Sorts like (row, column). */
    static long key(int row, int column) { return ((long) row << 32) | (column & 0xFFFFFFFFL); }

    /**
     * Converts IMG bytes into a new pack under root. A pack with the same map description (an older export of the
     * same region) is replaced. Returns the new pack.
     */
    static Pack convert(byte[] img, String fileName, String source, File root, long now, Progress progress)
            throws IOException {
        GarminImg map = new GarminImg(img);
        List<String> tiles = map.maps();
        if (tiles.isEmpty()) throw new IOException("No map data in the file");
        return convert(map.description(), tiles, map::polylines, fileName, source, root, now, progress);
    }

    /** Reads the lines of one part of a map. */
    interface Reader {
        void read(String part, GarminImg.LineSink sink);
    }

    /** The conversion itself, from any source of Garmin-typed lines (tests use synthetic ones). */
    static Pack convert(String description, List<String> tiles, Reader map, String fileName, String source,
            File root, long now, Progress progress) throws IOException {
        //noinspection ResultOfMethodCallIgnored
        root.mkdirs();
        int number = 1;
        for (Pack p : packs(root)) number = Math.max(number, p.number() + 1);
        File[] old = root.listFiles(f -> f.getName().endsWith(".tmp"));
        if (old != null) for (File f : old) deleteTree(f);
        String id = "p" + number;
        File tmp = new File(root, id + ".tmp");
        //noinspection ResultOfMethodCallIgnored
        tmp.mkdirs();

        // Pass 1: the lines, compactly. Squares hold (line, first point, last point) runs.
        List<int[]> points = new ArrayList<>();
        List<String> names = new ArrayList<>();
        List<Object[]> kinds = new ArrayList<>();
        Map<Long, IntList> squares = new HashMap<>();
        Set<Long> seen = new HashSet<>();
        Map<String, Integer> counts = new LinkedHashMap<>();
        double[] box = {90, 180, -90, -180};
        int done = 0;
        for (String tile : tiles) {
            map.read(tile, (type, label, units, count) -> {
                Object[] kind = TYPES.get(type);
                if (kind == null || count < 2) return;
                int[] pts = new int[count * 2];
                int n = 0;
                for (int i = 0; i < count; i++) {
                    int la = micro(GarminImg.unitsToDeg(units[2 * i]));
                    int lo = micro(GarminImg.unitsToDeg(units[2 * i + 1]));
                    if (n > 0 && la == pts[n - 2] && lo == pts[n - 1]) continue;
                    pts[n++] = la;
                    pts[n++] = lo;
                }
                if (n < 4) return;
                pts = Arrays.copyOf(pts, n);
                // Map tiles repeat lines along their borders.
                if (!seen.add(((long) type << 56) ^ ((long) Arrays.hashCode(pts) << 16) ^ n)) return;
                int line = points.size();
                points.add(pts);
                names.add(niceName(label));
                kinds.add(kind);
                counts.merge((String) kind[2], 1, Integer::sum);
                for (int i = 0; i < n; i += 2) {
                    box[0] = Math.min(box[0], pts[i] / 1e6);
                    box[1] = Math.min(box[1], pts[i + 1] / 1e6);
                    box[2] = Math.max(box[2], pts[i] / 1e6);
                    box[3] = Math.max(box[3], pts[i + 1] / 1e6);
                }
                for (Map.Entry<Long, List<int[]>> run : splitByTile(pts).entrySet()) {
                    IntList list = squares.computeIfAbsent(run.getKey(), k -> new IntList());
                    for (int[] range : run.getValue()) list.add3(line, range[0], range[1]);
                }
            });
            done++;
            if (progress != null && (done % 20 == 0 || done == tiles.size())) {
                progress.step("Reading the file: " + done + " of " + tiles.size() + " parts, " + points.size()
                        + " trails");
            }
        }
        if (points.isEmpty()) {
            deleteTree(tmp);
            throw new IOException("No trails found. Is this a \"trails only\" trail export?");
        }
        // Pass 2: one compressed JSON per square, in key order, and the index.
        long[] order = new long[squares.size()];
        int k = 0;
        for (Long key : squares.keySet()) order[k++] = key;
        Arrays.sort(order);
        long idBase = number * 100_000_000L;
        java.util.zip.Deflater deflater = new java.util.zip.Deflater(6);
        byte[] buf = new byte[65536];
        try (OutputStream data = new java.io.BufferedOutputStream(new FileOutputStream(new File(tmp, DATA)));
             java.io.DataOutputStream index = new java.io.DataOutputStream(new java.io.BufferedOutputStream(
                     new FileOutputStream(new File(tmp, INDEX))))) {
            index.writeInt(INDEX_VERSION);
            index.writeInt(order.length);
            long offset = 0;
            for (int i = 0; i < order.length; i++) {
                IntList runs = squares.remove(order[i]);
                StringBuilder json = new StringBuilder("{\"v\":1,\"w\":[");
                for (int r = 0; r < runs.n; r += 3) {
                    int line = runs.a[r];
                    if (r > 0) json.append(',');
                    Object[] kind = kinds.get(line);
                    entry(json, -(idBase + line + 1), names.get(line), (Integer) kind[0], (String) kind[1],
                            points.get(line), runs.a[r + 1], runs.a[r + 2]);
                }
                json.append("]}");
                deflater.reset();
                deflater.setInput(json.toString().getBytes(StandardCharsets.UTF_8));
                deflater.finish();
                int length = 0;
                while (!deflater.finished()) {
                    int n = deflater.deflate(buf);
                    data.write(buf, 0, n);
                    length += n;
                }
                index.writeInt((int) (order[i] >> 32));
                index.writeInt((int) order[i]);
                index.writeLong(offset);
                index.writeInt(length);
                offset += length;
                if (progress != null && (i + 1) % 2000 == 0) {
                    progress.step("Saving: " + (i + 1) + " of " + order.length + " map squares");
                }
            }
        } finally {
            deflater.end();
        }
        String name = description.isEmpty() ? stripExtension(fileName) : description;
        StringBuilder info = new StringBuilder("{");
        info.append("\"name\":").append(Json.quote(name))
                .append(",\"description\":").append(Json.quote(description))
                .append(",\"source\":").append(Json.quote(source))
                .append(",\"trails\":").append(points.size())
                .append(",\"squares\":").append(order.length)
                .append(",\"importedAt\":").append(now)
                .append(String.format(Locale.ROOT, ",\"minLat\":%.6f,\"minLon\":%.6f,\"maxLat\":%.6f,\"maxLon\":%.6f",
                        box[0], box[1], box[2], box[3]))
                .append(",\"counts\":{");
        boolean first = true;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (!first) info.append(',');
            first = false;
            info.append(Json.quote(e.getKey())).append(':').append(e.getValue());
        }
        info.append("}}");
        write(new File(tmp, INFO), info.toString());
        File target = new File(root, id);
        if (!tmp.renameTo(target)) {
            deleteTree(tmp);
            throw new IOException("Could not save the trails");
        }
        for (Pack p : packs(root)) {
            if (!p.id.equals(id) && !description.isEmpty() && description.equals(p.description)) delete(root, p.id);
        }
        for (Pack p : packs(root)) if (p.id.equals(id)) return p;
        throw new IOException("Could not read the saved trails back");
    }

    /** One way entry in the tile format, for points from..to (point indexes, inclusive). */
    private static void entry(StringBuilder out, long id, String name, int imba, String highway, int[] pts,
            int from, int to) {
        out.append("{\"i\":").append(id);
        if (!name.isEmpty()) out.append(",\"n\":").append(Json.quote(name));
        out.append(",\"s\":-1,\"m\":").append(imba).append(",\"h\":\"").append(highway).append("\",\"p\":[");
        int lastLat = 0, lastLon = 0;
        for (int p = from; p <= to; p++) {
            if (p > from) out.append(',');
            out.append(pts[2 * p] - lastLat).append(',').append(pts[2 * p + 1] - lastLon);
            lastLat = pts[2 * p];
            lastLon = pts[2 * p + 1];
        }
        out.append("]}");
    }

    /**
     * Cuts a line (interleaved micro-degrees) into runs per square, as {first point, last point} indexes: each run is
     * the line's consecutive segments touching that square, so a line crossing squares is found from either side.
     */
    static Map<Long, List<int[]>> splitByTile(int[] pts) {
        Map<Long, List<int[]>> runs = new LinkedHashMap<>();
        Map<Long, Integer> open = new LinkedHashMap<>();
        int count = pts.length / 2;
        for (int p = 1; p < count; p++) {
            Set<Long> touched = tilesOfSegment(pts[2 * p - 2], pts[2 * p - 1], pts[2 * p], pts[2 * p + 1]);
            for (java.util.Iterator<Map.Entry<Long, Integer>> it = open.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<Long, Integer> e = it.next();
                if (!touched.contains(e.getKey())) {
                    runs.computeIfAbsent(e.getKey(), x -> new ArrayList<>()).add(new int[] {e.getValue(), p - 1});
                    it.remove();
                }
            }
            for (Long tile : touched) if (!open.containsKey(tile)) open.put(tile, p - 1);
        }
        for (Map.Entry<Long, Integer> e : open.entrySet()) {
            runs.computeIfAbsent(e.getKey(), x -> new ArrayList<>()).add(new int[] {e.getValue(), count - 1});
        }
        return runs;
    }

    private static Set<Long> tilesOfSegment(int lat1, int lon1, int lat2, int lon2) {
        Tiles.Tile low = Tiles.Tile.at(Math.min(lat1, lat2) / 1e6, Math.min(lon1, lon2) / 1e6);
        Tiles.Tile high = Tiles.Tile.at(Math.max(lat1, lat2) / 1e6, Math.max(lon1, lon2) / 1e6);
        Set<Long> out = new java.util.LinkedHashSet<>();
        for (int r = low.row; r <= high.row; r++) {
            for (int c = low.column; c <= high.column; c++) out.add(key(r, c));
        }
        return out;
    }

    private static final class IntList {
        int[] a = new int[6];
        int n;

        void add3(int x, int y, int z) {
            if (n + 3 > a.length) a = Arrays.copyOf(a, a.length * 2);
            a[n++] = x;
            a[n++] = y;
            a[n++] = z;
        }
    }

    static int micro(double degrees) { return (int) Math.round(degrees * 1e6); }

    // ---- Trail names: Garmin 6-bit labels are upper case ----

    private static final Pattern PLACEHOLDERS = regex(
            "^(FALTA NOMBRE|SIN NOMBRE|NOMBRE Y DIFICULTAD.*|SENSE NOM|NO NAME|UNNAMED)\\n?$");
    private static final Pattern NO_NAME = regex("\\s*\\((FALTA NOMBRE|SIN NOMBRE)\\)");
    private static final Pattern CODE = regex("\\s*\\([A-Z]?\\d+[A-Z]\\d+\\)$");
    private static final Set<String> SMALL = new HashSet<>(Arrays.asList(
            "de", "del", "dels", "la", "les", "el", "els", "i", "y", "a", "al", "als", "per", "por", "en",
            "the", "of", "da", "do", "dos", "das", "los", "las", "lo", "sa", "es", "ses"));

    /** Android's regex engine is Unicode-aware by default and rejects UNICODE_CHARACTER_CLASS; desktop Java needs it. */
    private static Pattern regex(String re) {
        int flags = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
        try {
            return Pattern.compile(re, flags | Pattern.UNICODE_CHARACTER_CLASS);
        } catch (IllegalArgumentException android) {
            return Pattern.compile(re, flags);
        }
    }

    /** Title-cases a label, keeping small words lower; "" for placeholders like "NO NAME". */
    static String niceName(String s) {
        s = GarminImg.pyStrip(s);
        if (s.isEmpty() || PLACEHOLDERS.matcher(s).matches()) return "";
        s = GarminImg.pyStrip(NO_NAME.matcher(s).replaceAll(""));
        s = GarminImg.pyStrip(CODE.matcher(s).replaceAll(""));
        String[] words = s.toLowerCase(Locale.ROOT).trim().split("\\s+");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < words.length; i++) {
            String w = words[i];
            if (w.isEmpty()) continue;
            if (out.length() > 0) out.append(' ');
            if (i > 0 && SMALL.contains(w)) {
                out.append(w);
            } else if (w.length() > 2 && w.substring(0, 2).contains("'")) {
                out.append(w, 0, 2).append(w.substring(2, 3).toUpperCase(Locale.ROOT)).append(w.substring(3));
            } else {
                out.append(w.substring(0, 1).toUpperCase(Locale.ROOT)).append(w.substring(1));
            }
        }
        return out.toString();
    }

    private static String stripExtension(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static void write(File file, String text) throws IOException {
        try (OutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    static void deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }
}
