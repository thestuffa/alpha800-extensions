package alphaext.trails;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.xcadey.sdk.OperationResult;
import com.xcadey.sdk.RideRoute;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

/**
 * Trail tiles from the static tile site, kept on disk so a ride without signal can use what was fetched before.
 * Fetches one file at a time through the bike computer's network (Wi-Fi or the phone link). Main thread only,
 * except the status getters.
 */
final class TrailStore {
    interface Listener {
        /** Main thread: tiles were added or the status changed. */
        void onTrailsChanged();
    }

    /** Trails within this distance of the rider are kept loaded. */
    static final double AROUND_M = BuildConfig.RADIUS_M;
    /** Prefetch this far either side of a selected course. */
    static final double ROUTE_MARGIN_M = 300;
    static final int ROUTE_TILE_LIMIT = 200;
    /** The site is rebuilt monthly; older copies are fetched again but still used meanwhile. */
    private static final long STALE_MS = 30L * 24 * 3600 * 1000;
    private static final long COVERAGE_STALE_MS = 7L * 24 * 3600 * 1000;
    private static final int MAX_FILES = 2_000;
    private static final long PAUSE_MS = 300;
    private static final long OFFLINE_WAIT_MS = 30_000;
    private static final double UNLOAD_M = Math.max(6_000, 2 * AROUND_M);
    private static final String COVERAGE = "coverage.json";

    private static TrailStore instance;

    private final File dir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Tiles.Tile, List<Trail>> loaded = new HashMap<>();
    /** Imported trails (TrailImport packs) per square; every square looked at has an entry, maybe empty. */
    private final Map<Tiles.Tile, List<Trail>> imported = new HashMap<>();
    private final File importRoot;
    private final android.content.SharedPreferences prefs;
    /** Every imported file, and the ones switched on. */
    private volatile List<TrailImport.Pack> allPacks;
    private volatile List<TrailImport.Pack> packs;
    private final ArrayDeque<Tiles.Tile> queue = new ArrayDeque<>();
    private final Set<Tiles.Tile> queued = new HashSet<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Runnable pump = this::pump;
    private HostLink link;
    private boolean fetching;
    private int failures;
    private long resumeAt;
    private RideRoute prefetched;
    private volatile Set<Long> coverage;

    private volatile String lastResult = "No download yet";
    private volatile int fetchedCount;
    private volatile int pendingCount;

    private final Context app;

    private TrailStore(Context context) {
        app = context.getApplicationContext();
        dir = new File(app.getFilesDir(), "tiles-v1");
        importRoot = importRoot(context);
        prefs = context.getApplicationContext().getSharedPreferences(TrailsExtension.PREFS, Context.MODE_PRIVATE);
        allPacks = TrailImport.packs(importRoot);
        packs = active(allPacks);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File old = new File(context.getApplicationContext().getFilesDir(), "tiles");
        File[] oldFiles = old.listFiles();
        if (oldFiles != null) {
            // Overpass answers from the first test build; the format changed.
            for (File f : oldFiles) //noinspection ResultOfMethodCallIgnored
                f.delete();
            //noinspection ResultOfMethodCallIgnored
            old.delete();
        }
        File saved = new File(dir, COVERAGE);
        if (saved.exists()) {
            try {
                coverage = Tiles.coverage(read(saved));
            } catch (IOException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                saved.delete();
            }
        }
    }

    static File importRoot(Context context) {
        return new File(context.getApplicationContext().getFilesDir(), "imported");
    }

    /** Every imported file, on or off. */
    List<TrailImport.Pack> packs() { return allPacks; }

    /** The imported files switched on. */
    List<TrailImport.Pack> activePacks() { return packs; }

    /** Whether the downloaded OpenStreetMap trails are used. Any thread. */
    boolean osmOn() { return prefs.getBoolean("source.osm", true); }

    /** Whether an imported file is used. Any thread. */
    boolean packOn(String id) { return prefs.getBoolean("source." + id, true); }

    /** Main thread: switches a source on or off ("osm" or a file's id). */
    void setSource(String source, boolean on) {
        prefs.edit().putBoolean("source." + source, on).apply();
        if (source.equals("osm") && !on) {
            // Keep the files on disk for when it's switched on again, but stop using and fetching them.
            loaded.clear();
            queue.clear();
            queued.clear();
            pendingCount = fetching ? 1 : 0;
            prefetched = null;
        }
        importsChanged();
    }

    private List<TrailImport.Pack> active(List<TrailImport.Pack> all) {
        List<TrailImport.Pack> on = new ArrayList<>();
        for (TrailImport.Pack pack : all) if (packOn(pack.id)) on.add(pack);
        return on;
    }

    /** True when an imported trail file covers this position. */
    boolean importedCovers(double lat, double lon) {
        for (TrailImport.Pack p : packs) {
            if (lat >= p.minLat && lat <= p.maxLat && lon >= p.minLon && lon <= p.maxLon) return true;
        }
        return false;
    }

    /** Main thread: a trail file was imported or deleted. */
    void importsChanged() {
        allPacks = TrailImport.packs(importRoot);
        packs = active(allPacks);
        imported.clear();
        changed();
    }

    static TrailStore get(Context context) {
        if (instance == null) instance = new TrailStore(context);
        return instance;
    }

    void attach(HostLink link) {
        this.link = link;
        main.post(pump);
    }

    void addListener(Listener listener) { listeners.add(listener); }

    void removeListener(Listener listener) { listeners.remove(listener); }

    String lastResult() { return lastResult; }

    int pendingCount() { return pendingCount; }

    int loadedTiles() { return loaded.size(); }

    /** Disk space of the downloaded squares. */
    long cachedBytes() {
        File[] files = dir.listFiles();
        long total = 0;
        if (files != null) for (File f : files) total += f.length();
        return total;
    }

    int cachedTiles() {
        String[] names = dir.list((d, name) -> !name.equals(COVERAGE));
        return names == null ? 0 : names.length;
    }

    /** True when the tile site has no data for this position (the coverage list is known and lacks it). */
    boolean outsideCoverage(double lat, double lon) {
        Set<Long> cells = coverage;
        return cells != null && !cells.contains(Tiles.Tile.at(lat, lon).cell());
    }

    /** Loads or queues the squares around a position, nearest first, and drops squares far behind. */
    void ensureAround(double lat, double lon) {
        List<Tiles.Tile> tiles = Tiles.around(lat, lon, AROUND_M);
        // Front of the queue in reverse, so the nearest square is fetched first.
        for (int i = tiles.size() - 1; i >= 0; i--) request(tiles.get(i), true, true);
        if (!packs.isEmpty()) {
            for (Tiles.Tile tile : tiles) {
                if (!imported.containsKey(tile)) imported.put(tile, TrailImport.trailsIn(importRoot, packs, tile));
            }
        }
        for (Iterator<Tiles.Tile> it = loaded.keySet().iterator(); it.hasNext(); ) {
            if (it.next().distanceMeters(lat, lon) > UNLOAD_M) it.remove();
        }
        for (Iterator<Tiles.Tile> it = imported.keySet().iterator(); it.hasNext(); ) {
            if (it.next().distanceMeters(lat, lon) > UNLOAD_M) it.remove();
        }
        pump();
    }

    /** Queues the squares along a course that aren't on disk yet. Repeats for the same route do nothing. */
    void prefetch(RideRoute route) {
        if (route == null || route == prefetched) return;
        prefetched = route;
        for (Tiles.Tile tile : tilesOf(route)) request(tile, false, false);
        pump();
    }

    /** Queues the course's missing squares again, for the settings screen's download button. */
    void prefetchAgain(RideRoute route) {
        prefetched = null;
        prefetch(route);
        changed();
    }

    /** Course squares still missing from the disk cache, for the settings screen. */
    int missingAlong(RideRoute route) {
        int missing = 0;
        if (!osmOn()) return 0;
        for (Tiles.Tile tile : tilesOf(route)) {
            if (!inCoverage(tile)) continue;
            if (!file(tile, ".json").exists() && !file(tile, ".none").exists()) missing++;
        }
        return missing;
    }

    int tilesAlong(RideRoute route) { return tilesOf(route).size(); }

    private static List<Tiles.Tile> tilesOf(RideRoute route) {
        if (route == null) return new ArrayList<>();
        List<Double> lat = new ArrayList<>(), lon = new ArrayList<>();
        for (List<RideRoute.RoutePoint> segment : route.segments()) {
            for (RideRoute.RoutePoint point : segment) {
                lat.add(point.coordinate().latitude());
                lon.add(point.coordinate().longitude());
            }
        }
        double[] a = new double[lat.size()], b = new double[lon.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = lat.get(i);
            b[i] = lon.get(i);
        }
        return a.length < 2 ? new ArrayList<>() : Tiles.along(a, b, ROUTE_MARGIN_M, ROUTE_TILE_LIMIT);
    }

    /** Loaded trails on squares within radius meters of a position. */
    Collection<Trail> trailsNear(double lat, double lon, double radius) {
        Map<String, Trail> out = new LinkedHashMap<>();
        // Imported trails first, so with the same distance the rider's own file wins.
        List<Map<Tiles.Tile, List<Trail>>> sources = osmOn() ? Arrays.asList(imported, loaded)
                : java.util.Collections.singletonList(imported);
        for (Map<Tiles.Tile, List<Trail>> source : sources) {
            for (Map.Entry<Tiles.Tile, List<Trail>> entry : source.entrySet()) {
                if (entry.getKey().distanceMeters(lat, lon) > radius) continue;
                // Where a ticked file has trails, OpenStreetMap's are left out, as on the map layer.
                if (source == loaded && packHas(entry.getKey())) continue;
                for (Trail trail : entry.getValue()) out.put(trail.key, trail);
            }
        }
        return out.values();
    }

    /** True when a ticked file has trails in this square. */
    private boolean packHas(Tiles.Tile tile) {
        for (TrailImport.Pack pack : packs) {
            try {
                if (TrailImport.Index.of(new File(importRoot, pack.id)).contains(tile)) return true;
            } catch (IOException e) {
                // A damaged pack: ignore it.
            }
        }
        return false;
    }

    void clearCache() {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) //noinspection ResultOfMethodCallIgnored
            f.delete();
        loaded.clear();
        coverage = null;
        prefetched = null;
        lastResult = "Downloaded trails deleted";
        changed();
    }

    private boolean inCoverage(Tiles.Tile tile) {
        Set<Long> cells = coverage;
        return cells == null || cells.contains(tile.cell());
    }

    /** Makes a square available: from memory, from disk, or by queueing a download. */
    private void request(Tiles.Tile tile, boolean load, boolean front) {
        if (!osmOn() || !inCoverage(tile)) return;
        File json = file(tile, ".json");
        File none = file(tile, ".none");
        File present = json.exists() ? json : none.exists() ? none : null;
        boolean stale = present == null || System.currentTimeMillis() - present.lastModified() > STALE_MS;
        if (load && !loaded.containsKey(tile) && present != null) {
            try {
                loaded.put(tile, present == none ? new ArrayList<>() : Tiles.parse(tile, read(json)));
            } catch (IOException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                present.delete();
                stale = true;
            }
        }
        if (!stale || queued.contains(tile)) {
            if (front && queued.contains(tile) && queue.remove(tile)) queue.addFirst(tile);
            return;
        }
        queued.add(tile);
        if (front) queue.addFirst(tile);
        else queue.addLast(tile);
        pendingCount = queue.size() + (fetching ? 1 : 0);
    }

    private boolean coverageStale() {
        File saved = new File(dir, COVERAGE);
        return coverage == null || System.currentTimeMillis() - saved.lastModified() > COVERAGE_STALE_MS;
    }

    private void pump() {
        main.removeCallbacks(pump);
        if (fetching || link == null || !link.ready() || !osmOn()) return;
        boolean needCoverage = coverageStale() && (!queue.isEmpty() || coverage == null);
        if (!needCoverage && queue.isEmpty()) return;
        long wait = resumeAt - SystemClock.elapsedRealtime();
        if (wait > 0) {
            main.postDelayed(pump, wait);
            return;
        }
        fetching = true;
        if (needCoverage) {
            link.system().makeHttpRequest("GET", Tiles.BASE_URL + COVERAGE, null, null, false,
                    this::handleCoverage);
            return;
        }
        Tiles.Tile tile = queue.pollFirst();
        link.system().makeHttpRequest("GET", tile.url(), null, null, false, result -> handle(tile, result));
    }

    private void handleCoverage(OperationResult result) {
        Grants.result(app, Grant.NETWORK, result);
        fetching = false;
        if (result.status() == OperationResult.Status.OK && result.httpStatusCode() == 200) {
            try {
                String body = new String(result.httpBody(), StandardCharsets.UTF_8);
                coverage = Tiles.coverage(body);
                save(new File(dir, COVERAGE), body.getBytes(StandardCharsets.UTF_8));
                failures = 0;
                // Drop queued squares the site doesn't cover.
                for (Iterator<Tiles.Tile> it = queue.iterator(); it.hasNext(); ) {
                    Tiles.Tile tile = it.next();
                    if (!inCoverage(tile)) {
                        it.remove();
                        queued.remove(tile);
                    }
                }
            } catch (RuntimeException e) {
                failed("Unreadable coverage list: " + e.getMessage());
            }
        } else if (!temporary(result)) {
            failed(describe(result));
        }
        pendingCount = queue.size();
        changed();
        pump();
    }

    private void handle(Tiles.Tile tile, OperationResult result) {
        Grants.result(app, Grant.NETWORK, result);
        fetching = false;
        int http = result.httpStatusCode();
        if (result.status() == OperationResult.Status.OK && (http == 200 || http == 404)) {
            try {
                List<Trail> trails = new ArrayList<>();
                if (http == 200) {
                    String body = new String(result.httpBody(), StandardCharsets.UTF_8);
                    trails = Tiles.parse(tile, body);
                    save(file(tile, ".json"), body.getBytes(StandardCharsets.UTF_8));
                    //noinspection ResultOfMethodCallIgnored
                    file(tile, ".none").delete();
                } else {
                    save(file(tile, ".none"), new byte[0]);
                }
                loaded.put(tile, trails);
                queued.remove(tile);
                failures = 0;
                fetchedCount++;
                lastResult = "Downloaded " + fetchedCount + (fetchedCount == 1 ? " square" : " squares") + " via "
                        + result.httpTransport();
                resumeAt = SystemClock.elapsedRealtime() + PAUSE_MS;
            } catch (RuntimeException e) {
                queued.remove(tile);
                lastResult = "Unreadable trail square " + tile + ": " + e.getMessage();
            }
        } else if (temporary(result)) {
            queue.addFirst(tile);
        } else {
            queued.remove(tile);
            if (result.status() == OperationResult.Status.DENIED) {
                queue.clear();
                queued.clear();
            }
            lastResult = describe(result);
        }
        pendingCount = queue.size();
        changed();
        pump();
    }

    /**
     * For a failure worth retrying, sets the wait and the status line and returns true: offline waits 30 s; busy
     * or failed requests wait 5 s, doubling up to 2 minutes.
     */
    private boolean temporary(OperationResult result) {
        OperationResult.Status status = result.status();
        int http = result.httpStatusCode();
        if (status == OperationResult.Status.OFFLINE) {
            resumeAt = SystemClock.elapsedRealtime() + OFFLINE_WAIT_MS;
            lastResult = "Offline (no Wi-Fi or phone link); trying again in " + OFFLINE_WAIT_MS / 1000 + " s";
            return true;
        }
        boolean retry = status == OperationResult.Status.TIMEOUT || status == OperationResult.Status.FAILED
                || status == OperationResult.Status.BUSY || status == OperationResult.Status.UNAVAILABLE
                || (status == OperationResult.Status.OK && (http == 429 || http >= 500));
        if (!retry) return false;
        failures++;
        long delay = Math.min(120_000, 5_000L << Math.min(5, failures - 1));
        resumeAt = SystemClock.elapsedRealtime() + delay;
        lastResult = describe(result) + "; trying again in " + delay / 1000 + " s";
        return true;
    }

    /** A failure retrying won't fix soon (site missing, bad data): try again in 10 minutes. */
    private void failed(String reason) {
        lastResult = reason;
        resumeAt = SystemClock.elapsedRealtime() + 600_000;
    }

    private static String describe(OperationResult result) {
        switch (result.status()) {
            case OK: return "Tile site answered HTTP " + result.httpStatusCode();
            case DENIED: return "Network access not allowed: allow it in Ride extensions";
            default: return "Request failed: " + result.status();
        }
    }

    private File file(Tiles.Tile tile, String suffix) { return new File(dir, tile.key() + suffix); }

    /** Downloaded squares with trails (not the empty ones). Any thread. */
    List<File> cachedFiles() {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json") && !name.equals(COVERAGE));
        return files == null ? new ArrayList<>() : Arrays.asList(files);
    }

    File cachedFile(Tiles.Tile tile) { return file(tile, ".json"); }

    static String read(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    private void save(File target, byte[] bytes) {
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(bytes);
        } catch (IOException ignored) {
            // The square stays in memory for this ride.
        }
        File[] files = dir.listFiles((d, name) -> !name.equals(COVERAGE));
        if (files != null && files.length > MAX_FILES) {
            Arrays.sort(files, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
            for (int i = 0; i < files.length - MAX_FILES; i++) //noinspection ResultOfMethodCallIgnored
                files[i].delete();
        }
    }

    private void changed() {
        for (Listener listener : listeners) listener.onTrailsChanged();
    }
}
