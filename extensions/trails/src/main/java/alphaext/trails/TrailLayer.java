package alphaext.trails;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;

import com.xcadey.sdk.MapOverlayFile;
import com.xcadey.sdk.OperationResult;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

/**
 * The offline trail layer: the trails written into Mapsforge map files and installed on the bike computer's map, so
 * they show at every zoom, with names and one-way arrows, even when the extension isn't running. One overlay per
 * trail source switched on: each imported file, and the downloaded OpenStreetMap squares no active file covers.
 * Each is rebuilt only when what it is made of changed; a source switched off loses its overlay. Main thread,
 * except the getters.
 */
final class TrailLayer {
    interface Listener {
        /** Main thread: the status or the installed layers changed. */
        void onLayerChanged();
    }

    static final String PREFIX = "trails-";
    static final String OSM = PREFIX + "osm";
    private static final String TAG = "TrailLayer";
    private static final String THEME_ASSET = "trail-layer.xml";
    private static final long DEBOUNCE_MS = 3_000;
    private static final String DENIED = "Allow offline map overlays in Ride extensions to see trails at every zoom.";

    private static TrailLayer instance;

    private final Context context;
    private final TrailStore store;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final Runnable run = this::run;
    private HostLink link;
    private boolean running;
    private boolean again;
    private volatile String status = "Not checked yet";
    /** The imported files whose overlay is installed. */
    private volatile Set<String> packsInstalled;
    private volatile Set<Tiles.Tile> osmSquares = Collections.emptySet();
    private long lastProgress;

    private TrailLayer(Context context) {
        this.context = context.getApplicationContext();
        store = TrailStore.get(context);
        prefs = this.context.getSharedPreferences("layer", Context.MODE_PRIVATE);
        packsInstalled = installedPacks();
        osmSquares = squares(prefs.getString(OSM + ".squares", ""));
    }

    static TrailLayer get(Context context) {
        if (instance == null) instance = new TrailLayer(context);
        return instance;
    }

    void addListener(Listener listener) { listeners.add(listener); }

    void removeListener(Listener listener) { listeners.remove(listener); }

    /** What the layer is doing, for the log. */
    String status() { return status; }

    /** For the settings screen: what the rider should know or do now, or null when all is well. */
    String notice() {
        String s = status;
        if (s.startsWith("Building") || s.startsWith("Installing")) {
            int percent = s.lastIndexOf("… ");
            return "Updating map trails…" + (percent > 0 ? s.substring(percent + 1) : "");
        }
        if (s.startsWith("Couldn't")) return "Map trails couldn't be updated.";
        return null;
    }

    /** True when an installed overlay draws the trails at this position, so the live lines can leave them out. */
    boolean covers(double lat, double lon) {
        Tiles.Tile square = Tiles.Tile.at(lat, lon);
        if (osmSquares.contains(square)) return true;
        Set<String> installed = packsInstalled;
        if (installed.isEmpty()) return false;
        for (TrailImport.Pack pack : store.activePacks()) {
            if (!installed.contains(pack.id)) continue;
            try {
                if (TrailImport.Index.of(new File(TrailStore.importRoot(context), pack.id)).contains(square)) {
                    return true;
                }
            } catch (IOException e) {
                // A damaged pack: not covered.
            }
        }
        return false;
    }

    /** Checks the installed overlays against the trails soon, and rebuilds what changed. */
    void refresh(HostLink link) {
        if (link == null) return;
        this.link = link;
        main.removeCallbacks(run);
        main.postDelayed(run, DEBOUNCE_MS);
    }

    /** Builds and installs the overlays again, even if nothing changed. */
    void rebuild(HostLink link) {
        SharedPreferences.Editor edit = prefs.edit();
        for (String key : prefs.getAll().keySet()) if (key.endsWith(".sig")) edit.remove(key);
        edit.apply();
        this.link = link;
        main.removeCallbacks(run);
        run();
    }

    private void run() {
        HostLink link = this.link;
        if (link == null || !link.ready()) return;
        if (running) {
            again = true;
            return;
        }
        running = true;
        link.system().listMapOverlayFiles(result -> {
            Grants.result(context, Grant.OVERLAYS, result);
            switch (result.status()) {
                case OK:
                    Set<String> installed = new HashSet<>();
                    for (MapOverlayFile file : result.mapOverlayFiles()) installed.add(file.id());
                    worker.execute(() -> plan(installed));
                    return;
                case UNAVAILABLE:
                    finish("This XCADEY app can't install map layers; trails are drawn as live lines.");
                    return;
                case DENIED:
                    forget();
                    finish(DENIED);
                    return;
                default:
                    finish("Couldn't check the map layer: " + result.status());
            }
        });
    }

    /** Worker thread: what each overlay should be made of, and whether that changed. */
    private void plan(Set<String> installed) {
        try {
            File root = TrailStore.importRoot(context);
            List<TrailImport.Pack> packs = store.activePacks();
            List<Step> wanted = new ArrayList<>();
            Set<Tiles.Tile> packSquares = new HashSet<>();
            StringBuilder active = new StringBuilder();
            // The host keeps at most 8 overlays per extension: one is for OpenStreetMap.
            int room = store.osmOn() ? 7 : 8;
            for (TrailImport.Pack pack : packs) {
                if (wanted.size() >= room) break;
                TrailImport.Index index = TrailImport.Index.of(new File(root, pack.id));
                List<Tiles.Tile> squares = new ArrayList<>(index.keys.length);
                for (long key : index.keys) squares.add(new Tiles.Tile((int) (key >> 32), (int) key));
                packSquares.addAll(squares);
                active.append('|').append(pack.id).append(':').append(pack.importedAt);
                List<TrailImport.Pack> one = Collections.singletonList(pack);
                wanted.add(new Step(PREFIX + pack.id, pack.name, "v1|" + pack.id + ":" + pack.importedAt, squares,
                        square -> TrailImport.trailsIn(root, one, square)));
            }
            if (store.osmOn()) {
                List<Tiles.Tile> osm = new ArrayList<>();
                long hash = active.toString().hashCode();
                for (File file : store.cachedFiles()) {
                    Tiles.Tile square = Tiles.squareOf(file.getName());
                    if (square == null || packSquares.contains(square)) continue;
                    osm.add(square);
                    hash = hash * 31 + file.getName().hashCode();
                    hash = hash * 31 + file.lastModified();
                }
                wanted.add(new Step(OSM, "OpenStreetMap trails", "v1|" + Long.toHexString(hash) + "|" + osm.size(),
                        osm, square -> Tiles.parse(square, TrailStore.read(store.cachedFile(square)))));
            }
            List<Step> steps = new ArrayList<>();
            Set<String> keep = new HashSet<>();
            for (Step step : wanted) {
                if (step.squares.isEmpty()) continue;
                keep.add(step.id);
                boolean same = step.sig.equals(prefs.getString(step.id + ".sig", null));
                if (!installed.contains(step.id) || !same) steps.add(step);
            }
            // Overlays of sources switched off, deleted or left empty: removed. Removing is safe to repeat.
            Set<String> known = new HashSet<>(installed);
            for (String key : prefs.getAll().keySet()) {
                if (key.endsWith(".sig")) known.add(key.substring(0, key.length() - 4));
            }
            for (String id : known) {
                if (id.startsWith(PREFIX) && !keep.contains(id)) steps.add(0, Step.removal(id));
            }
            main.post(() -> {
                if (!installed.contains(OSM)) osmSquares = Collections.emptySet();
                Set<String> on = new HashSet<>();
                for (String id : installed) {
                    if (id.startsWith(PREFIX) && !id.equals(OSM) && prefs.getString(id + ".sig", null) != null) {
                        on.add(id.substring(PREFIX.length()));
                    }
                }
                packsInstalled = on;
                next(steps);
            });
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "plan", e);
            main.post(() -> finish("Couldn't read the trails: " + e.getMessage()));
        }
    }

    private static final class Step {
        final String id;
        final String label;
        final String sig;
        final List<Tiles.Tile> squares;
        final LayerBuilder.Loader loader;
        LayerBuilder.Result result;
        File map;

        Step(String id, String label, String sig, List<Tiles.Tile> squares, LayerBuilder.Loader loader) {
            this.id = id;
            this.label = label;
            this.sig = sig;
            this.squares = squares;
            this.loader = loader;
        }

        /** Takes an overlay off the map. */
        static Step removal(String id) { return new Step(id, null, null, Collections.emptyList(), null); }
    }

    /** Main thread: removes, or builds then installs, the next overlay. */
    private void next(List<Step> steps) {
        if (steps.isEmpty()) {
            finish(summary());
            return;
        }
        Step step = steps.remove(0);
        HostLink link = this.link;
        if (link == null || !link.ready()) {
            finish("Map layer waits for the connection");
            return;
        }
        if (step.squares.isEmpty()) {
            link.system().removeMapOverlayFile(step.id, result -> {
                if (result.status() == OperationResult.Status.OK) {
                    SharedPreferences.Editor edit = prefs.edit();
                    for (String key : prefs.getAll().keySet()) if (key.startsWith(step.id + ".")) edit.remove(key);
                    edit.apply();
                    if (step.id.equals(OSM)) osmSquares = Collections.emptySet();
                    else packsInstalled = without(packsInstalled, step.id.substring(PREFIX.length()));
                }
                next(steps);
            });
            return;
        }
        status = "Building the map layer (" + step.label + ")…";
        changed();
        worker.execute(() -> {
            try {
                File dir = new File(context.getCacheDir(), "layer");
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                step.map = new File(dir, step.id + ".map");
                long start = SystemClock.elapsedRealtime();
                step.result = LayerBuilder.build(step.map, step.squares, step.loader, System.currentTimeMillis(),
                        (done, total) -> {
                            progress(step, done, total);
                            return true;
                        });
                Log.i(TAG, step.id + ": " + step.result.trails + " trails, " + step.map.length() + " bytes, "
                        + (SystemClock.elapsedRealtime() - start) + " ms");
                main.post(() -> install(step, steps));
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "build", e);
                main.post(() -> finish("Couldn't build the map layer: " + e.getMessage()));
            }
        });
    }

    private void progress(Step step, int done, int total) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastProgress < 700) return;
        lastProgress = now;
        status = String.format(Locale.ROOT, "Building the map layer (%s)… %d%%", step.label, 100 * done / total);
        main.post(this::changed);
    }

    private void install(Step step, List<Step> steps) {
        HostLink link = this.link;
        if (link == null || !link.ready()) {
            finish("Map layer waits for the connection");
            return;
        }
        status = "Installing the map layer (" + step.label + ")…";
        changed();
        ParcelFileDescriptor map = null, theme = null;
        try {
            File themeFile = new File(step.map.getParentFile(), THEME_ASSET);
            try (InputStream in = context.getAssets().open(THEME_ASSET);
                 OutputStream out = new FileOutputStream(themeFile)) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            map = ParcelFileDescriptor.open(step.map, ParcelFileDescriptor.MODE_READ_ONLY);
            theme = ParcelFileDescriptor.open(themeFile, ParcelFileDescriptor.MODE_READ_ONLY);
        } catch (IOException e) {
            close(map);
            close(theme);
            finish("Couldn't open the map layer: " + e.getMessage());
            return;
        }
        ParcelFileDescriptor mapFd = map, themeFd = theme;
        long bytes = step.map.length();
        link.system().setMapOverlayFile(step.id, step.label, mapFd, themeFd, result -> {
            close(mapFd);
            close(themeFd);
            Grants.result(context, Grant.OVERLAYS, result);
            //noinspection ResultOfMethodCallIgnored
            step.map.delete();
            Log.i(TAG, "install " + step.id + ": " + result.status());
            if (result.status() != OperationResult.Status.OK) {
                if (result.status() == OperationResult.Status.DENIED) forget();
                finish(result.status() == OperationResult.Status.DENIED
                        ? DENIED
                        : "Couldn't install the map layer: " + result.status());
                return;
            }
            SharedPreferences.Editor edit = prefs.edit().putString(step.id + ".sig", step.sig)
                    .putString(step.id + ".label", step.label)
                    .putInt(step.id + ".trails", step.result.trails).putLong(step.id + ".bytes", bytes)
                    .putLong(step.id + ".at", System.currentTimeMillis());
            if (step.id.equals(OSM)) {
                edit.putString(OSM + ".squares", join(step.squares));
                osmSquares = new HashSet<>(step.squares);
            } else {
                Set<String> on = new HashSet<>(packsInstalled);
                on.add(step.id.substring(PREFIX.length()));
                packsInstalled = on;
            }
            edit.apply();
            next(steps);
        });
    }

    /** The host dropped our overlays (grant revoked): build them again once allowed. */
    private void forget() {
        prefs.edit().clear().apply();
        packsInstalled = Collections.emptySet();
        osmSquares = Collections.emptySet();
    }

    private String summary() {
        StringBuilder s = new StringBuilder();
        for (String key : new java.util.TreeSet<>(prefs.getAll().keySet())) {
            if (!key.endsWith(".sig")) continue;
            String id = key.substring(0, key.length() - 4);
            if (s.length() > 0) s.append('\n');
            s.append(String.format(Locale.ROOT, "%s: %,d trails, %.1f MB", prefs.getString(id + ".label", id),
                    prefs.getInt(id + ".trails", 0), prefs.getLong(id + ".bytes", 0) / 1e6));
        }
        return s.length() == 0 ? "No trails to put on the map yet" : "On the map at every zoom:\n" + s;
    }

    private void finish(String text) {
        status = text;
        Log.i(TAG, text.replace('\n', ' '));
        running = false;
        changed();
        if (again) {
            again = false;
            main.removeCallbacks(run);
            main.postDelayed(run, DEBOUNCE_MS);
        }
    }

    private void changed() {
        for (Listener listener : listeners) listener.onLayerChanged();
    }

    private static void close(ParcelFileDescriptor fd) {
        if (fd == null) return;
        try {
            fd.close();
        } catch (IOException ignored) {
            // Nothing to do.
        }
    }

    private Set<String> installedPacks() {
        Set<String> on = new HashSet<>();
        for (String key : prefs.getAll().keySet()) {
            if (key.startsWith(PREFIX) && key.endsWith(".sig") && !key.startsWith(OSM + ".")) {
                on.add(key.substring(PREFIX.length(), key.length() - 4));
            }
        }
        return on;
    }

    private static Set<String> without(Set<String> set, String item) {
        Set<String> out = new HashSet<>(set);
        out.remove(item);
        return out;
    }

    private static String join(List<Tiles.Tile> squares) {
        StringBuilder s = new StringBuilder();
        for (Tiles.Tile t : squares) {
            if (s.length() > 0) s.append(',');
            s.append(t.key());
        }
        return s.toString();
    }

    private static Set<Tiles.Tile> squares(String text) {
        Set<Tiles.Tile> out = new HashSet<>();
        for (String part : text.split(",")) {
            Tiles.Tile square = Tiles.squareOf(part);
            if (square != null) out.add(square);
        }
        return out;
    }
}
