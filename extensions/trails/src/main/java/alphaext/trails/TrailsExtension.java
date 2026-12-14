package alphaext.trails;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.MapCoordinate;
import com.xcadey.sdk.MapOverlayChange;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideState;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeyExtension;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.HostLink;

public final class TrailsExtension extends XcadeyExtension implements HostLink.Observer, TrailStore.Listener {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(ConfigurationListener.Scope.RIDING_LOCATION,
            ConfigurationListener.Scope.RIDE_ROUTE, ConfigurationListener.Scope.RIDER_PROFILE);
    /** Map lines are drawn for graded trails this close to the rider. */
    static final double MAP_RADIUS_M = BuildConfig.RADIUS_M;
    /** Lines published at most; the host's per-extension overlay cap isn't documented. */
    static final int MAX_MAP_LINES = BuildConfig.MAX_LINES;
    private static final double MAP_REFRESH_M = 200;
    private static final float LINE_WIDTH_DP = 4;
    /** The trail being ridden is drawn wider. */
    private static final float RIDING_WIDTH_DP = 9;
    private static final int NIGHT_BLACK = 0xFFE0E0E0;

    private volatile HostLink link;
    private TrailStore store;
    private RidingLocation lastLocation;
    /** Where the rider is (or the build's test position); null until the first location. */
    private MapCoordinate here;
    private final HeadingTracker heading = new HeadingTracker();
    private volatile Matcher.Match match;
    private volatile String message = "Waiting for GPS";

    private MapOverlayChange.Emitter map;
    /** Line id → its color and width as last sent. */
    private final Map<String, String> published = new HashMap<>();
    /** The trail drawn wide, or 0. */
    private long mapRidingId;
    private final TrailAnnouncer announcer = new TrailAnnouncer();
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable resend = () -> {
        published.clear();
        refreshMap(true);
    };
    private RideState lastRideState;
    /** The last "Riding on" alert and the host's answer, for the settings screen. */
    static volatile String lastAlert = "none yet";
    private double mapLat = Double.NaN, mapLon = Double.NaN;
    /** Black trails are drawn light on the night map. */
    private boolean mapDark;
    private boolean mapDirty;

    @Override
    protected String extensionId() {
        return "trails";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = TrailStore.get(this);
        store.addListener(this);
        link = HostLink.acquire(this, SCOPES, false, this);
        store.attach(link);
    }

    @Override
    public void onDestroy() {
        store.removeListener(this);
        link.release(this);
        super.onDestroy();
    }

    @Override
    public void onHostChanged(HostLink link) {
        // The first call comes from inside HostLink.acquire, before onCreate has stored the link.
        this.link = link;
        store.attach(link);
        store.prefetch(link.route());
        RideState state = link.rideState();
        if (state != lastRideState && state == RideState.IDLE) announcer.reset();
        lastRideState = state;
        RidingLocation location = link.location();
        // A test build doesn't wait for the host's location, which may not come indoors.
        boolean testStart = TESTING && location == null && here == null && link.riding();
        if (!testStart && (location == null || location == lastLocation)) {
            updateMessage();
            return;
        }
        lastLocation = location;
        here = TESTING ? new MapCoordinate(BuildConfig.TEST_LAT, BuildConfig.TEST_LON) : location.coordinate();
        FieldTheme.remember(this, here.latitude(), here.longitude());
        Double degrees = !Double.isNaN(BuildConfig.TEST_HEADING) ? (Double) BuildConfig.TEST_HEADING
                : location == null ? null : location.headingDegrees();
        heading.update(here.latitude(), here.longitude(), degrees);
        store.ensureAround(here.latitude(), here.longitude());
        rematch();
        refreshMap(false);
    }

    @Override
    public void onTrailsChanged() {
        mapDirty = true;
        rematch();
        refreshMap(false);
    }

    /** Debug builds made with -PtrailTestPosition=lat,lon[,heading] act as if the rider were there. */
    private static final boolean TESTING = !Double.isNaN(BuildConfig.TEST_LAT);

    private void rematch() {
        MapCoordinate here = this.here;
        if (here == null) {
            updateMessage();
            return;
        }
        Matcher.Match previous = match;
        Collection<Trail> near = store.trailsNear(here.latitude(), here.longitude(), Matcher.NEAREST_M);
        match = Matcher.match(near, here.latitude(), here.longitude(), heading.degrees(),
                previous != null && previous.onTrail ? previous.trail : null);
        if (BuildConfig.DEBUG && match != null && (previous == null || previous.trail != match.trail)) {
            android.util.Log.i("TrailsMap", "Trail: " + match.trail.displayName() + ", " + match.trail.label() + " "
                    + match.trail.difficulty() + (match.trail.imported() ? ", imported" : ", OSM") + ", "
                    + Math.round(match.distanceMeters) + " m" + (match.onTrail ? " (on it)" : ""));
        }
        Trail riding = match != null && match.onTrail ? match.trail : null;
        if ((riding == null ? 0 : riding.id) != mapRidingId) mapDirty = true;
        announce(riding);
        updateMessage();
    }

    /** Shows "Riding on …" for a few seconds when the rider settles on a named trail (setting "announce"). */
    private void announce(Trail riding) {
        HostLink link = this.link;
        if (link == null || !link.riding()) return;
        Trail trail = announcer.update(android.os.SystemClock.elapsedRealtime(), riding);
        if (trail == null || !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("announce", true)) return;
        // The alert's title has room for two short lines: the name goes there, whole.
        String title = trail.name;
        String detail = "Riding on · " + trail.difficulty() + (trail.oneway != 0 ? " · one-way" : "");
        link.system().showRideAlert("trail", title, detail, ALERT_MS, result -> lastAlert = title + ": " + result.status());
    }

    static final String PREFS = "trails";
    private static final int ALERT_MS = 4000;

    private void updateMessage() {
        HostLink link = this.link;
        if (link == null) return;
        if (link.access(ConfigurationListener.Scope.RIDING_LOCATION) == ConfigurationListener.Access.DENIED) {
            message = "Allow ride location";
        } else if (here == null) {
            message = link.riding() ? "Waiting for GPS" : "Starts with the ride";
        } else if (store.outsideCoverage(here.latitude(), here.longitude())
                && !store.importedCovers(here.latitude(), here.longitude())) {
            message = "No trail data for this area yet";
        } else if (store.pendingCount() > 0 && store.loadedTiles() == 0
                && !store.importedCovers(here.latitude(), here.longitude())) {
            message = "Loading trails…";
        } else if (store.loadedTiles() == 0 && !store.importedCovers(here.latitude(), here.longitude())) {
            message = store.lastResult();
        } else {
            message = "No trails within " + (int) Matcher.NEAREST_M + " m";
        }
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        if (!"current-trail".equals(fieldId)) return null;
        int width = FieldCanvas.width(config);
        int height = FieldCanvas.height(config);
        FieldTheme theme = theme();
        if (config.isPreview()) {
            return FieldValue.graphic(TrailField.views(this, Samples.onTrail(), null, null, width, height, theme));
        }
        HostLink current = link;
        return FieldValue.graphic(TrailField.views(this, match, message, current == null ? null : current.profile(),
                width, height, theme));
    }

    private FieldTheme theme() {
        MapCoordinate here = this.here;
        if (here == null) return FieldTheme.current(this, null, null);
        return FieldTheme.current(this, here.latitude(), here.longitude());
    }

    @Override
    protected Runnable startMap(MapOverlayChange.Emitter emitter) {
        map = emitter;
        published.clear();
        mapDirty = true;
        refreshMap(true);
        // Lines sent while the ride's map page is still being built are sometimes not drawn until the page is
        // rebuilt: send them all again a little later.
        main.removeCallbacks(resend);
        main.postDelayed(resend, 5_000);
        main.postDelayed(resend, 15_000);
        return () -> {
            if (map == emitter) {
                map = null;
                main.removeCallbacks(resend);
            }
        };
    }

    /** Publishes lines for graded trails around the rider, adding and removing only what changed. */
    private void refreshMap(boolean force) {
        MapOverlayChange.Emitter emitter = map;
        MapCoordinate here = this.here;
        if (emitter == null || here == null) return;
        double lat = here.latitude(), lon = here.longitude();
        boolean moved = Double.isNaN(mapLat) || Geo.distance(mapLat, mapLon, lat, lon) > MAP_REFRESH_M;
        boolean dark = theme().dark;
        if (!force && !moved && !mapDirty && dark == mapDark) return;
        Matcher.Match current = match;
        Trail riding = current != null && current.onTrail ? current.trail : null;
        mapRidingId = riding == null ? 0 : riding.id;
        mapDark = dark;
        mapLat = lat;
        mapLon = lon;
        mapDirty = false;

        Map<String, MapOverlayChange> wanted = new HashMap<>();
        Map<String, String> styles = new HashMap<>();
        for (MapLines.Line line : MapLines.around(store.trailsNear(lat, lon, MAP_RADIUS_M), lat, lon,
                MAP_RADIUS_M, MAX_MAP_LINES, riding)) {
            List<MapCoordinate> points = new ArrayList<>(line.lat.length);
            for (int i = 0; i < line.lat.length; i++) points.add(new MapCoordinate(line.lat[i], line.lon[i]));
            int color = dark && line.color == Trail.BLACK ? NIGHT_BLACK : line.color;
            float width = riding != null && line.trailId == riding.id ? RIDING_WIDTH_DP : LINE_WIDTH_DP;
            wanted.put(line.id, MapOverlayChange.polyline(line.id, points, color, width));
            styles.put(line.id, color + "/" + width);
        }
        List<MapOverlayChange> changes = new ArrayList<>();
        Set<String> gone = new HashSet<>(published.keySet());
        gone.removeAll(wanted.keySet());
        for (String id : gone) {
            changes.add(MapOverlayChange.remove(id));
            published.remove(id);
        }
        for (Map.Entry<String, MapOverlayChange> entry : wanted.entrySet()) {
            String style = styles.get(entry.getKey());
            if (style.equals(published.get(entry.getKey()))) continue;
            changes.add(entry.getValue());
            published.put(entry.getKey(), style);
        }
        // The host takes at most 16 changes per batch.
        for (int i = 0; i < changes.size(); i += 16) {
            emitter.publish(new ArrayList<>(changes.subList(i, Math.min(changes.size(), i + 16))));
        }
        if (BuildConfig.DEBUG) {
            int fromFiles = 0;
            for (String id : published.keySet()) if (id.startsWith("p")) fromFiles++;
            android.util.Log.i("TrailsMap", "lines " + published.size() + " (" + fromFiles + " from trail files)"
                    + ", changes " + changes.size()
                    + ", trails near " + store.trailsNear(lat, lon, MAP_RADIUS_M).size());
        }
    }

    /** The GPS course when the host has one, else the bearing between fixes at least 8 m apart. */
    static final class HeadingTracker {
        private double lat = Double.NaN, lon = Double.NaN;
        private Double degrees;

        void update(double latitude, double longitude, Double reported) {
            if (reported != null) {
                degrees = reported;
                lat = latitude;
                lon = longitude;
                return;
            }
            if (Double.isNaN(lat)) {
                lat = latitude;
                lon = longitude;
                return;
            }
            if (Geo.distance(lat, lon, latitude, longitude) >= 8) {
                degrees = Geo.bearing(lat, lon, latitude, longitude);
                lat = latitude;
                lon = longitude;
            }
        }

        Double degrees() { return degrees; }
    }
}
