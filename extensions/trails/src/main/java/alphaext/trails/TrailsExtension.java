package alphaext.trails;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.FitField;
import com.xcadey.sdk.FitRideWriter;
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
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

public final class TrailsExtension extends XcadeyExtension
        implements HostLink.Observer, TrailStore.Listener, TrailLayer.Listener {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(ConfigurationListener.Scope.RIDING_LOCATION,
            ConfigurationListener.Scope.RIDE_ROUTE, ConfigurationListener.Scope.RIDER_PROFILE);
    /** Map lines are drawn for graded trails this close to the rider. */
    static final double MAP_RADIUS_M = BuildConfig.RADIUS_M;
    /**
     * Lines published at most, nearest first. XCADEY keeps 16 overlays per extension (48 in all) and answers "busy"
     * to a batch that would go over, which the emitter doesn't report: more lines would leave random ones drawn.
     */
    static final int MAX_MAP_LINES = BuildConfig.MAX_LINES;
    private static final double MAP_REFRESH_M = 200;
    private static final float LINE_WIDTH_DP = 4;
    /** The trail being ridden is drawn wider. */
    private static final float RIDING_WIDTH_DP = 9;
    private static final int NIGHT_BLACK = 0xFFE0E0E0;

    private volatile HostLink link;
    private TrailStore store;
    private TrailLayer layer;
    private RidingLocation lastLocation;
    /** Where the rider is (or the build's test position); null until the first location. */
    private MapCoordinate here;
    private final HeadingTracker heading = new HeadingTracker();
    // Each trail ridden goes into the ride file as an event. Recording also keeps the extension running for the
    // whole ride, which the alerts need: otherwise the bike computer runs it only while the map or a field is shown.
    private static final FitField FIT_TRAIL = new FitField(0, FitField.Type.STRING, "trail", "");
    private static final FitField FIT_GRADE = new FitField(1, FitField.Type.STRING, "trail_grade", "");
    private FitRideWriter fit;
    private volatile Matcher.Match match;
    private volatile Junctions.Junction junction;
    /** Where the junction last alerted is, so each one is announced once. */
    private double alertedLat = Double.NaN, alertedLon = Double.NaN;
    /** Alert this close to a junction. */
    private static final double JUNCTION_ALERT_M = 60;
    private static final int JUNCTION_ALERT_MS = 7000;
    private volatile String message = "Waiting for GPS";

    private MapOverlayChange.Emitter map;
    /** Line id → its color and width as last sent. */
    private final Map<String, String> published = new HashMap<>();
    /** The trail drawn wide, or 0. */
    private long mapRidingId;
    private final TrailAnnouncer announcer = new TrailAnnouncer();
    private RideState lastRideState;
    /** The last trail alert and the host's answer, for the settings screen. */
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
        layer = TrailLayer.get(this);
        store.addListener(this);
        layer.addListener(this);
        link = HostLink.acquire(this, SCOPES, false, this);
        store.attach(link);
    }

    @Override
    public void onDestroy() {
        store.removeListener(this);
        layer.removeListener(this);
        link.release(this);
        super.onDestroy();
    }

    private Grants.FitWatch fitWatch;

    /** Learns from each ride whether XCADEY lets this extension write FIT data. */
    private Grants.FitWatch fitWatch() {
        if (fitWatch == null) fitWatch = new Grants.FitWatch(this);
        return fitWatch;
    }

    @Override
    public void onHostChanged(HostLink link) {
        fitWatch().recording(link.riding());
        // The first call comes from inside HostLink.acquire, before onCreate has stored the link.
        this.link = link;
        store.attach(link);
        store.prefetch(link.route());
        RideState state = link.rideState();
        if (state != lastRideState && state == RideState.IDLE) announcer.reset();
        lastRideState = state;
        // Rebuilding the map layer takes a while: only between rides. The first call comes before onCreate.
        if (layer != null && link.ready() && link.rideStateKnown() && !link.riding()) layer.refresh(link);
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
        HostLink link = this.link;
        if (link != null && link.ready() && link.rideStateKnown() && !link.riding()) layer.refresh(link);
    }

    @Override
    public void onLayerChanged() {
        mapDirty = true;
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
        Junctions.Junction previousJunction = junction;
        junction = Junctions.ahead(near, match, here.latitude(), here.longitude());
        if (BuildConfig.DEBUG && junction != null && (previousJunction == null
                || !previousJunction.key().equals(junction.key()))) {
            StringBuilder b = new StringBuilder();
            for (Junctions.Branch branch : junction.branches) b.append(" | ").append(branch.describe());
            android.util.Log.i("TrailsMap", "Junction in " + Math.round(junction.distanceMeters) + " m" + b);
        }
        announce(riding);
        announceJunction();
        updateMessage();
    }

    /** Shows `Trail: "name"` for a few seconds when the rider settles on a named trail (setting "announce"). */
    private void announce(Trail riding) {
        HostLink link = this.link;
        if (link == null || !link.riding()) return;
        Trail trail = announcer.update(android.os.SystemClock.elapsedRealtime(), riding);
        FitRideWriter writer = fit;
        if (trail != null && writer != null) {
            String name = trail.name.length() > 60 ? trail.name.substring(0, 60) : trail.name;
            writer.writeEvent(java.util.Arrays.asList(FIT_TRAIL.value(name), FIT_GRADE.value(trail.difficulty())),
                    result -> {});
        }
        if (trail == null || !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("announce", true)) return;
        String dot = trail.dot();
        String title = (dot.isEmpty() ? "" : dot + " ") + trail.name;
        link.system().showRideAlert("trail", title, null, ALERT_MS, result -> {
            Grants.result(this, Grant.ALERTS, result);
            lastAlert = title + ": " + result.status();
        });
    }

    /** Lists the ways out once per junction as the rider gets near it (setting "junction-alert"). */
    private void announceJunction() {
        HostLink link = this.link;
        Junctions.Junction next = junction;
        if (link == null || !link.riding() || next == null || next.distanceMeters > JUNCTION_ALERT_M
                || !next.worthTelling()
                || (!Double.isNaN(alertedLat) && Geo.distance(alertedLat, alertedLon, next.lat, next.lon) < 30)) {
            return;
        }
        alertedLat = next.lat;
        alertedLon = next.lon;
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("junction-alert", true)) return;
        // The title is drawn large, so it only has the turns and the distance ("← 60 m"); the trail names go on
        // the smaller second line. The way carrying on isn't listed.
        String distance = alphaext.common.Units.distance(next.distanceMeters, link.profile());
        List<Junctions.Branch> exits = new ArrayList<>();
        for (Junctions.Branch b : next.branches) if (!b.continuing) exits.add(b);
        StringBuilder arrows = new StringBuilder();
        List<String> names = new ArrayList<>();
        for (Junctions.Branch b : exits) {
            if (arrows.indexOf(b.alertArrow()) < 0) arrows.append(b.alertArrow());
            names.add(exits.size() == 1 ? b.alertName() : b.alertText());
        }
        String title = arrows + " " + distance;
        String text = String.join("   ", names);
        if (title.length() > 100) title = title.substring(0, 99) + "…";
        if (text.length() > 300) text = text.substring(0, 299) + "…";
        String shown = title;
        link.system().showRideAlert("junction", title, text, JUNCTION_ALERT_MS,
                result -> {
                    Grants.result(this, Grant.ALERTS, result);
                    lastAlert = shown + ": " + result.status();
                });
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
        } else if (!store.osmOn() && !store.importedCovers(here.latitude(), here.longitude())) {
            message = store.activePacks().isEmpty() ? "No trail source switched on" : "No trail file covers this area";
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
        int width = FieldCanvas.width(config);
        int height = FieldCanvas.height(config);
        FieldTheme theme = theme();
        if ("next-junction".equals(fieldId)) {
            HostLink current = link;
            if (config.isPreview()) {
                return FieldValue.graphic(JunctionField.views(this, Samples.junction(), null, null, width, height,
                        theme));
            }
            Matcher.Match m = match;
            String message = m != null && m.onTrail ? "No junction in " + (int) Junctions.LOOKAHEAD_M + " m"
                    : "Ride a trail to see junctions";
            return FieldValue.graphic(JunctionField.views(this, junction, message,
                    current == null ? null : current.profile(), width, height, theme));
        }
        if (!"current-trail".equals(fieldId)) return null;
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
    protected Runnable startFit(FitRideWriter writer) {
        fitWatch().started();
        fit = writer;
        return () -> {
            if (fit == writer) fit = null;
        };
    }

    @Override
    protected Runnable startMap(MapOverlayChange.Emitter emitter) {
        Grants.set(this, Grant.MAP, true);
        map = emitter;
        published.clear();
        mapDirty = true;
        refreshMap(true);
        return () -> {
            if (map == emitter) map = null;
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

        Map<String, MapOverlayChange> wanted = new LinkedHashMap<>();
        Map<String, String> styles = new HashMap<>();
        for (MapLines.Line line : MapLines.around(store.trailsNear(lat, lon, MAP_RADIUS_M), lat, lon,
                MAP_RADIUS_M, MAX_MAP_LINES, riding)) {
            boolean ridden = riding != null && line.trailId == riding.id;
            // The installed map layer already draws it; the trail being ridden is still drawn wider on top.
            if (!ridden && layer.covers(line.lat[0], line.lon[0])) continue;
            List<MapCoordinate> points = new ArrayList<>(line.lat.length);
            for (int i = 0; i < line.lat.length; i++) points.add(new MapCoordinate(line.lat[i], line.lon[i]));
            int color = dark && line.color == Trail.BLACK ? NIGHT_BLACK : line.color;
            float width = ridden ? RIDING_WIDTH_DP : LINE_WIDTH_DP;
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
