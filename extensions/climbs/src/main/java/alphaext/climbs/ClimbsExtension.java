package alphaext.climbs;

import android.os.SystemClock;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.MapCoordinate;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideNavigation;
import com.xcadey.sdk.RideRoute;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeyExtension;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.HostLink;

/**
 * Works out the road ahead and its climbs: along the selected course when there is one, otherwise by guessing the
 * road from the rider's position and heading on the downloaded road squares.
 */
public final class ClimbsExtension extends XcadeyExtension implements HostLink.Observer, RoadStore.Listener {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(ConfigurationListener.Scope.RIDING_LOCATION,
            ConfigurationListener.Scope.RIDE_ROUTE, ConfigurationListener.Scope.RIDE_NAVIGATION,
            ConfigurationListener.Scope.RIDER_PROFILE);
    static final double LOOKAHEAD_M = 5_000;
    private static final long UPDATE_MS = 1_000;
    private static final long KEEP_MS = 30_000;
    /** When a result last came from a position (elapsed realtime), across service instances. */
    private static volatile long locatedAt = -1;
    private static final double ENSURE_EVERY_M = 100;

    /** The road ahead, or why there's none. Shared with the settings screen's previews. */
    static final class Result {
        final Profile profile;
        final String message;

        Result(Profile profile, String message) {
            this.profile = profile;
            this.message = message;
        }
    }

    static volatile Result result = new Result(null, "Starts with the ride");

    private volatile HostLink link;
    private RoadStore store;
    private long updatedAt;
    private double[] ensuredAt;
    private long ensuredClock;
    private RideRoute courseRoute;
    private double[][] course;
    private double courseLength;

    @Override
    protected String extensionId() {
        return "climbs-ahead";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        store = RoadStore.get(this);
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
        RidingLocation location = link.location();
        if (location != null) {
            FieldTheme.remember(this, location.coordinate().latitude(), location.coordinate().longitude());
            Heading.update(location);
        }
        update(false);
    }

    @Override
    public void onRoadsChanged() {
        update(true);
    }

    private void update(boolean force) {
        long now = SystemClock.elapsedRealtime();
        // Only location updates are throttled: they come every second. Without a location nothing else may follow
        // a change (connected, ride started), so it must show at once.
        HostLink current = link;
        boolean moving = current != null && current.ready() && current.location() != null;
        if (!force && moving && now - updatedAt < UPDATE_MS) return;
        updatedAt = now;
        if (moving) locatedAt = now;
        else if (keepsLast(locatedAt, now)) return;
        result = compute(current);
    }

    /**
     * XCADEY binds the service only while the field is on screen, so a new one starts each time the page comes back
     * and has no position for a few seconds: the last result stays until then, rather than "Waiting for GPS".
     */
    static boolean keepsLast(long locatedAt, long now) {
        return locatedAt >= 0 && now - locatedAt < KEEP_MS;
    }

    private Result compute(HostLink link) {
        if (link == null || !link.ready()) return new Result(null, "Starts with the ride");
        RidingLocation location = link.location();
        if (location == null) {
            return new Result(null, link.access(ConfigurationListener.Scope.RIDING_LOCATION)
                    == ConfigurationListener.Access.DENIED ? "Allow ride location" : "Waiting for GPS");
        }
        MapCoordinate here = location.coordinate();
        Profile onCourse = alongCourse(link.route(), link.navigation());
        if (onCourse != null) return new Result(onCourse, null);
        Double heading = Heading.degrees();
        ensure(here.latitude(), here.longitude(), heading);
        switch (store.state(here.latitude(), here.longitude())) {
            case OUTSIDE: return new Result(null, "No road map here");
            case NO_NETWORK: return new Result(null, "Allow network requests");
            case WAITING: return new Result(null, "Loading roads");
            default: break;
        }
        if (heading == null) return new Result(null, "Waiting for a heading");
        Network network = store.network();
        Network.Match match = network.match(here.latitude(), here.longitude(), heading);
        if (match == null) return new Result(null, "Not on a road or track");
        Network.Path path = network.ahead(match, LOOKAHEAD_M);
        if (path.incomplete && path.length() < 500) return new Result(null, "Loading roads");
        return new Result(Profile.of(path.points, path.unsureFrom), null);
    }

    /** Loads squares around and ahead, again after moving a little or every 15 s. */
    private void ensure(double lat, double lon, Double heading) {
        long now = SystemClock.elapsedRealtime();
        if (ensuredAt != null && Geo.distance(lat, lon, ensuredAt[0], ensuredAt[1]) < ENSURE_EVERY_M
                && now - ensuredClock < 15_000) {
            return;
        }
        ensuredAt = new double[] {lat, lon};
        ensuredClock = now;
        store.ensure(lat, lon, heading);
    }

    /** The climbs on the selected course from the rider's progress, or null when not following one. */
    private Profile alongCourse(RideRoute route, RideNavigation navigation) {
        if (route == null || navigation == null || navigation.offRoute() || !route.hasUsableElevation()) return null;
        Double remaining = navigation.remainingCourseDistanceMeters();
        if (remaining == null) return null;
        if (route != courseRoute) {
            courseRoute = route;
            course = points(route);
            courseLength = 0;
            for (int i = 1; i < course[0].length; i++) {
                courseLength += Geo.distance(course[0][i - 1], course[1][i - 1], course[0][i], course[1][i]);
            }
        }
        double total = courseLength;
        double[] lat = course[0], lon = course[1];
        Double length = route.distanceMeters();
        // The host's course length and the drawn points can differ a little: scale the remaining distance.
        double scale = length != null && length > 0 ? total / length : 1;
        return Profile.course(lat, lon, course[2], Math.max(0, total - remaining * scale), LOOKAHEAD_M);
    }

    private static double[][] points(RideRoute route) {
        List<double[]> all = new ArrayList<>();
        for (List<RideRoute.RoutePoint> segment : route.segments()) {
            for (RideRoute.RoutePoint p : segment) {
                Double e = p.elevationMeters();
                all.add(new double[] {p.coordinate().latitude(), p.coordinate().longitude(),
                        e == null ? Double.NaN : e});
            }
        }
        double[][] out = new double[3][all.size()];
        for (int i = 0; i < all.size(); i++) {
            out[0][i] = all.get(i)[0];
            out[1][i] = all.get(i)[1];
            out[2][i] = all.get(i)[2];
        }
        return out;
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        if (!"next-climb".equals(fieldId)) return null;
        int width = FieldCanvas.width(config), height = FieldCanvas.height(config);
        HostLink current = link;
        RidingLocation location = current == null ? null : current.location();
        FieldTheme theme = location == null ? FieldTheme.current(this, null, null)
                : FieldTheme.current(this, location.coordinate().latitude(), location.coordinate().longitude());
        if (config.isPreview()) {
            return FieldValue.graphic(ClimbField.views(this, Profile.sample(), null, null, width, height, theme));
        }
        Result now = result;
        return FieldValue.graphic(ClimbField.views(this, now.profile, now.message,
                current == null ? null : current.profile(), width, height, theme));
    }
}
