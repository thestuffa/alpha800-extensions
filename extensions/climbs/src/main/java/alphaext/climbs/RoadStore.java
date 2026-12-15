package alphaext.climbs;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.xcadey.sdk.OperationResult;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

/**
 * Road squares from the static tile site, kept on disk so a ride without signal can use what was fetched before.
 * Fetches one file at a time through the bike computer's network (Wi-Fi or the phone link). Main thread only,
 * except the getters marked otherwise.
 */
final class RoadStore {
    interface Listener {
        /** Main thread: squares were added. */
        void onRoadsChanged();
    }

    /** Squares are loaded this far around the rider, and this far ahead in the direction of travel. */
    static final double AROUND_M = 1_500;
    static final double AHEAD_M = 6_000;
    private static final double UNLOAD_M = 9_000;
    /** The site is rebuilt monthly; older copies are fetched again but still used meanwhile. */
    private static final long STALE_MS = 30L * 24 * 3600 * 1000;
    private static final long COVERAGE_STALE_MS = 7L * 24 * 3600 * 1000;
    private static final int MAX_FILES = 3_000;
    private static final long PAUSE_MS = 300;
    private static final long OFFLINE_WAIT_MS = 30_000;
    private static final String COVERAGE = "coverage.json";
    static final double CELL_DEGREES = 0.25;

    enum State { WAITING, OUTSIDE, NO_NETWORK, READY }

    private static RoadStore instance;

    private final Context app;
    private final File dir;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<Long, List<RoadTile.Piece>> loaded = new HashMap<>();
    private final ArrayDeque<int[]> queue = new ArrayDeque<>();
    private final Set<Long> queued = new HashSet<>();
    private final List<Listener> listeners = new ArrayList<>();
    private final Runnable pump = this::pump;
    private HostLink link;
    private boolean fetching;
    private int failures;
    private long resumeAt;
    private volatile Set<Long> coverage;
    private volatile boolean denied;
    private Network network;

    private RoadStore(Context context) {
        app = context.getApplicationContext();
        dir = new File(app.getFilesDir(), "roads-v1");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File saved = new File(dir, COVERAGE);
        if (saved.exists()) {
            try {
                coverage = coverage(read(saved));
            } catch (IOException | RuntimeException | JSONException e) {
                //noinspection ResultOfMethodCallIgnored
                saved.delete();
            }
        }
    }

    static RoadStore get(Context context) {
        if (instance == null) instance = new RoadStore(context);
        return instance;
    }

    void attach(HostLink link) {
        this.link = link;
        main.post(pump);
    }

    void addListener(Listener listener) { listeners.add(listener); }

    void removeListener(Listener listener) { listeners.remove(listener); }

    /** The loaded squares as one network, rebuilt only after squares change. */
    Network network() {
        if (network == null) network = new Network(loaded);
        return network;
    }

    /** Whether there can be roads at this position. Any thread. */
    State state(double lat, double lon) {
        Set<Long> cells = coverage;
        if (cells != null && !cells.contains(cell(lat, lon))) return State.OUTSIDE;
        int[] square = RoadTile.tileOf(lat, lon);
        if (loaded.containsKey(RoadTile.key(square[0], square[1]))) return State.READY;
        return denied ? State.NO_NETWORK : State.WAITING;
    }

    static long cell(double lat, double lon) {
        return RoadTile.key((int) Math.floor(lat / CELL_DEGREES), (int) Math.floor(lon / CELL_DEGREES));
    }

    /**
     * Loads or queues the squares around a position and ahead of it, nearest first, and drops squares far away.
     * Without a heading, only the squares around.
     */
    void ensure(double lat, double lon, Double heading) {
        List<int[]> squares = wanted(lat, lon, heading);
        for (int i = squares.size() - 1; i >= 0; i--) request(squares.get(i));
        boolean dropped = false;
        for (Iterator<Long> it = loaded.keySet().iterator(); it.hasNext(); ) {
            long key = it.next();
            int row = (int) (key >> 32), column = (int) key;
            double cLat = (row + 0.5) * RoadTile.DEGREES, cLon = (column + 0.5) * RoadTile.DEGREES;
            if (Geo.distance(lat, lon, cLat, cLon) > UNLOAD_M) {
                it.remove();
                dropped = true;
            }
        }
        if (dropped) network = null;
        pump();
    }

    /** Squares around and ahead, nearest first. */
    static List<int[]> wanted(double lat, double lon, Double heading) {
        List<int[]> out = new ArrayList<>();
        Set<Long> seen = new HashSet<>();
        double kx = Geo.metersPerDegreeLon(lat);
        // Rings of points around the rider, then a widening fan ahead.
        for (double r = 0; r <= AROUND_M; r += 500) {
            for (int a = 0; a < 360; a += r == 0 ? 360 : 30) {
                add(out, seen, lat + r * Math.cos(Math.toRadians(a)) / Geo.METERS_PER_DEGREE_LAT,
                        lon + r * Math.sin(Math.toRadians(a)) / kx);
            }
        }
        if (heading != null) {
            for (double r = 1_000; r <= AHEAD_M; r += 500) {
                for (int a = -40; a <= 40; a += 20) {
                    double b = Math.toRadians(heading + a);
                    add(out, seen, lat + r * Math.cos(b) / Geo.METERS_PER_DEGREE_LAT, lon + r * Math.sin(b) / kx);
                }
            }
        }
        return out;
    }

    private static void add(List<int[]> out, Set<Long> seen, double lat, double lon) {
        int[] square = RoadTile.tileOf(lat, lon);
        if (seen.add(RoadTile.key(square[0], square[1]))) out.add(square);
    }

    private boolean inCoverage(int[] square) {
        Set<Long> cells = coverage;
        return cells == null || cells.contains(cell((square[0] + 0.5) * RoadTile.DEGREES,
                (square[1] + 0.5) * RoadTile.DEGREES));
    }

    /** Makes a square available: from memory, from disk, or by queueing a download (at the front). */
    private void request(int[] square) {
        long key = RoadTile.key(square[0], square[1]);
        if (!inCoverage(square)) return;
        File bin = file(square, ".bin");
        File none = file(square, ".none");
        File present = bin.exists() ? bin : none.exists() ? none : null;
        boolean stale = present == null || System.currentTimeMillis() - present.lastModified() > STALE_MS;
        if (!loaded.containsKey(key) && present != null) {
            try {
                loaded.put(key, present == none ? new ArrayList<>() : RoadTile.decode(Files.readAllBytes(bin.toPath())));
                network = null;
                changed();
            } catch (IOException | RuntimeException e) {
                //noinspection ResultOfMethodCallIgnored
                present.delete();
                stale = true;
            }
        }
        if (!stale) return;
        if (queued.contains(key)) {
            for (Iterator<int[]> it = queue.iterator(); it.hasNext(); ) {
                int[] q = it.next();
                if (q[0] == square[0] && q[1] == square[1]) {
                    it.remove();
                    break;
                }
            }
        }
        queued.add(key);
        queue.addFirst(square);
    }

    private boolean coverageStale() {
        File saved = new File(dir, COVERAGE);
        return coverage == null || System.currentTimeMillis() - saved.lastModified() > COVERAGE_STALE_MS;
    }

    private void pump() {
        main.removeCallbacks(pump);
        if (fetching || link == null || !link.ready()) return;
        boolean needCoverage = coverageStale() && (!queue.isEmpty() || coverage == null);
        if (!needCoverage && queue.isEmpty()) return;
        long wait = resumeAt - SystemClock.elapsedRealtime();
        if (wait > 0) {
            main.postDelayed(pump, wait);
            return;
        }
        fetching = true;
        if (needCoverage) {
            link.system().makeHttpRequest("GET", BuildConfig.TILES_URL + COVERAGE, null, null, false,
                    this::handleCoverage);
            return;
        }
        int[] square = queue.pollFirst();
        link.system().makeHttpRequest("GET", BuildConfig.TILES_URL + square[0] + "/" + square[1] + ".bin", null,
                null, false, result -> handle(square, result));
    }

    private void handleCoverage(OperationResult result) {
        Grants.result(app, Grant.NETWORK, result);
        fetching = false;
        denied = result.status() == OperationResult.Status.DENIED;
        if (result.status() == OperationResult.Status.OK && result.httpStatusCode() == 200) {
            try {
                String body = new String(result.httpBody(), StandardCharsets.UTF_8);
                coverage = coverage(body);
                save(new File(dir, COVERAGE), body.getBytes(StandardCharsets.UTF_8));
                failures = 0;
                for (Iterator<int[]> it = queue.iterator(); it.hasNext(); ) {
                    int[] square = it.next();
                    if (!inCoverage(square)) {
                        it.remove();
                        queued.remove(RoadTile.key(square[0], square[1]));
                    }
                }
                changed();
            } catch (JSONException | RuntimeException e) {
                resumeAt = SystemClock.elapsedRealtime() + 600_000;
            }
        } else {
            retryLater(result);
        }
        pump();
    }

    private void handle(int[] square, OperationResult result) {
        Grants.result(app, Grant.NETWORK, result);
        fetching = false;
        long key = RoadTile.key(square[0], square[1]);
        denied = result.status() == OperationResult.Status.DENIED;
        int http = result.httpStatusCode();
        if (result.status() == OperationResult.Status.OK && (http == 200 || http == 404)) {
            try {
                List<RoadTile.Piece> pieces = new ArrayList<>();
                if (http == 200) {
                    byte[] body = result.httpBody();
                    pieces = RoadTile.decode(body);
                    save(file(square, ".bin"), body);
                    //noinspection ResultOfMethodCallIgnored
                    file(square, ".none").delete();
                } else {
                    save(file(square, ".none"), new byte[0]);
                }
                loaded.put(key, pieces);
                network = null;
                failures = 0;
                resumeAt = SystemClock.elapsedRealtime() + PAUSE_MS;
                changed();
            } catch (RuntimeException e) {
                android.util.Log.w("ClimbsAhead", "Unreadable road square " + square[0] + "/" + square[1], e);
            }
            queued.remove(key);
        } else if (retryLater(result)) {
            queue.addFirst(square);
        } else {
            queued.remove(key);
            if (denied) {
                queue.clear();
                queued.clear();
            }
        }
        pump();
    }

    /** For a failure worth retrying, sets the wait and returns true: offline 30 s, otherwise 5 s doubling to 2 min. */
    private boolean retryLater(OperationResult result) {
        OperationResult.Status status = result.status();
        int http = result.httpStatusCode();
        if (status == OperationResult.Status.OFFLINE) {
            resumeAt = SystemClock.elapsedRealtime() + OFFLINE_WAIT_MS;
            return true;
        }
        boolean retry = status == OperationResult.Status.TIMEOUT || status == OperationResult.Status.FAILED
                || status == OperationResult.Status.BUSY || status == OperationResult.Status.UNAVAILABLE
                || (status == OperationResult.Status.OK && (http == 429 || http >= 500));
        if (!retry) return false;
        failures++;
        resumeAt = SystemClock.elapsedRealtime() + Math.min(120_000, 5_000L << Math.min(5, failures - 1));
        return true;
    }

    /** The covered 0.25° cells listed in coverage.json. */
    static Set<Long> coverage(String body) throws JSONException {
        JSONObject json = new JSONObject(body);
        if (Math.abs(json.getDouble("cellDegrees") - CELL_DEGREES) > 1e-9) {
            throw new IllegalArgumentException("Unexpected coverage cell size");
        }
        JSONArray cells = json.getJSONArray("cells");
        Set<Long> out = new HashSet<>();
        for (int i = 0; i < cells.length(); i++) {
            JSONArray cell = cells.getJSONArray(i);
            out.add(RoadTile.key(cell.getInt(0), cell.getInt(1)));
        }
        return out;
    }

    private File file(int[] square, String suffix) { return new File(dir, square[0] + "_" + square[1] + suffix); }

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
        for (Listener listener : listeners) listener.onRoadsChanged();
    }
}
