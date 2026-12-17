package alphaext.range;

import android.os.SystemClock;
import android.util.Log;

import com.xcadey.sdk.BikeConfiguration;
import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.FitField;
import com.xcadey.sdk.FitRideWriter;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideNavigation;
import com.xcadey.sdk.XcadeyExtension;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.Units;

/**
 * Follows the e-bike battery through the ride, learns how fast this rider and bike use it, and projects it to the
 * end of the course. Declaring a FIT writer keeps the service bound for the whole ride, so it keeps learning while
 * its fields are off screen.
 */
public final class RangeExtension extends XcadeyExtension implements HostLink.Observer {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(
            ConfigurationListener.Scope.RIDE_NAVIGATION, ConfigurationListener.Scope.RIDER_PROFILE,
            ConfigurationListener.Scope.BIKES, ConfigurationListener.Scope.RIDING_LOCATION); // location: field colours
    private static final String TAG = "EbikeRange";
    private static final int ALERT_MS = 12_000;
    private static final long SAVE_EVERY_MS = 30_000;
    private static final FitField FIT_USED = new FitField(0, FitField.Type.FLOAT32, "battery_used", "%");
    private static final FitField FIT_PER_KM = new FitField(1, FitField.Type.FLOAT32, "battery_per_km", "%/km");
    private static final FitField FIT_PER_100M = new FitField(2, FitField.Type.FLOAT32, "battery_per_100m", "%");

    /** The ride in progress, shared with the settings screen's previews. */
    static volatile Energy energy;
    static volatile Double capacityWh;

    private volatile HostLink link;
    private long rideStart;
    private String bike;
    private Plan.Warning warning = new Plan.Warning();
    private long savedAt;
    private long fitAt;
    private FitRideWriter fit;
    private Grants.FitWatch fitWatch;

    @Override
    protected String extensionId() {
        return "ebike-range";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        link = HostLink.acquire(this, SCOPES, true, this);
    }

    @Override
    public void onDestroy() {
        save();
        link.release(this);
        super.onDestroy();
    }

    private Grants.FitWatch fitWatch() {
        if (fitWatch == null) fitWatch = new Grants.FitWatch(this);
        return fitWatch;
    }

    @Override
    public void onHostChanged(HostLink link) {
        fitWatch().recording(link.riding());
        if (!link.ready() || !link.rideStateKnown()) return;
        if (!link.riding()) {
            finishRide();
            return;
        }
        RideMetrics metrics = link.metrics();
        Double total = metrics == null ? null : metrics.get(RideMetrics.Metric.TOTAL_ELAPSED_SECONDS);
        if (total == null) return;
        long now = metrics.sampledAtMillis() > 0 ? metrics.sampledAtMillis() : System.currentTimeMillis();
        long start = now - Math.round(total * 1000);
        if (energy == null || Math.abs(start - rideStart) > Store.SAME_RIDE_MS) startRide(link, metrics, start);
        Double capacity = metrics.get(RideMetrics.Metric.EBIKE_CAPACITY_WH);
        if (capacity != null && capacity > 50) capacityWh = capacity;
        Double battery = metrics.get(RideMetrics.Metric.EBIKE_BATTERY_PERCENT);
        if (battery == null) return;
        Double meters = metrics.get(RideMetrics.Metric.DISTANCE_METERS);
        Double climb = metrics.get(RideMetrics.Metric.ASCENT_METERS);
        energy.update(battery, meters == null ? 0 : meters, climb == null ? 0 : climb);
        long clock = SystemClock.elapsedRealtime();
        if (clock - savedAt >= SAVE_EVERY_MS) save();
        if (fit != null && clock - fitAt >= 60_000) writeSession();
        warn(link);
    }

    private void startRide(HostLink link, RideMetrics metrics, long start) {
        finishRide();
        rideStart = start;
        bike = activeBike(link.bikes());
        Double capacity = metrics.get(RideMetrics.Metric.EBIKE_CAPACITY_WH);
        capacityWh = capacity != null && capacity > 50 ? capacity : null;
        Energy next = new Energy(Energy.learn(Store.rides(this, bike), capacityWh));
        double[] saved = Store.savedRide(this, start, bike);
        if (saved != null) next.restore(saved);
        warning = new Plan.Warning();
        energy = next;
        Log.i(TAG, "Ride on " + bike + (next.rates.learned ? ", learned rates" : ", typical rates")
                + (saved != null ? ", resumed" : ""));
    }

    /** Keeps the finished ride for learning when it used enough battery to say something. */
    private void finishRide() {
        Energy done = energy;
        if (done == null) return;
        energy = null;
        Energy.Ride ride = done.ride();
        if (ride != null && ride.usedPercent >= Energy.MIN_RIDE_PERCENT) Store.addRide(this, bike, ride);
        Store.clearRide(this);
    }

    private void save() {
        Energy current = energy;
        if (current == null || !current.started()) return;
        savedAt = SystemClock.elapsedRealtime();
        Store.saveRide(this, rideStart, bike, current.state());
    }

    static String activeBike(List<BikeConfiguration> bikes) {
        if (bikes != null) {
            for (BikeConfiguration b : bikes) if (b.isActive()) return b.id();
        }
        return "default";
    }

    static Plan plan(Energy energy, RideNavigation navigation) {
        if (navigation == null) return null;
        Double remaining = navigation.remainingDistanceMeters();
        if (remaining == null) remaining = navigation.remainingCourseDistanceMeters();
        return Plan.of(energy, remaining, navigation.remainingAscentMeters());
    }

    private void warn(HostLink link) {
        if (!Store.alert(this)) return;
        RideNavigation navigation = link.navigation();
        if (navigation == null || navigation.arrived()) return;
        Plan plan = plan(energy, navigation);
        if (plan == null) return;
        int reserve = Store.reserve(this);
        int kind = warning.check(plan.arrive, reserve);
        if (kind == Plan.Warning.NONE) return;
        String title;
        String detail;
        if (kind == Plan.Warning.EMPTY) {
            double perMeter = plan.need / Math.max(1, plan.meters);
            title = "Battery runs out before the finish";
            detail = "About " + Units.distance(-plan.arrive / perMeter, link.profile()) + " short riding like so far.";
        } else {
            title = "Battery at finish " + RangeField.percent(plan.arrive);
            detail = String.format(Locale.ROOT, "Below your %d%% reserve.", reserve);
        }
        link.system().showRideAlert("battery-finish", title, detail, ALERT_MS, result -> {
            Grants.result(this, Grant.ALERTS, result);
            Log.i(TAG, "Alert " + title + ": " + result.status());
        });
    }

    @Override
    protected Runnable startFit(FitRideWriter writer) {
        fitWatch().started();
        fit = writer;
        writeSession();
        return () -> {
            if (fit == writer) fit = null;
        };
    }

    /** Battery used on the ride and per km and 100 m of climbing, in the ride summary. */
    private void writeSession() {
        FitRideWriter writer = fit;
        Energy current = energy;
        fitAt = SystemClock.elapsedRealtime();
        if (writer == null || current == null || current.meters() < 1000) return;
        double used = current.used();
        double hundreds = current.climb() / 100;
        writer.writeSession(Arrays.asList(FIT_USED.value(used), FIT_PER_KM.value(used / (current.meters() / 1000)),
                FIT_PER_100M.value(hundreds < 0.5 ? 0 : used / hundreds)), result -> {});
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        int width = FieldCanvas.width(config), height = FieldCanvas.height(config);
        FieldTheme theme = FieldTheme.current(this, link);
        if (config.isPreview()) {
            return FieldValue.graphic(RangeField.views(this, RangeField.sample(fieldId), width, height, theme));
        }
        HostLink current = link;
        RangeField.Card card = card(fieldId, current, energy, capacityWh, Store.reserve(this));
        return card == null ? null : FieldValue.graphic(RangeField.views(this, card, width, height, theme));
    }

    /** What a field shows now; also used by the previews screen. */
    static RangeField.Card card(String fieldId, HostLink link, Energy energy, Double capacity, int reserve) {
        String title;
        switch (fieldId) {
            case "battery-at-finish": title = "At finish"; break;
            case "battery-range": title = "Battery left for"; break;
            case "battery-use": title = "Battery use"; break;
            default: return null;
        }
        if (link == null || Boolean.FALSE.equals(link.metricsGranted())) {
            return RangeField.message(title, "Allow live metrics");
        }
        if (energy == null) return RangeField.message(title, "Starts with the ride");
        if (!energy.started()) return RangeField.message(title, "No e-bike battery");
        switch (fieldId) {
            case "battery-at-finish": {
                RideNavigation navigation = link.navigation();
                if (navigation == null && link.access(ConfigurationListener.Scope.RIDE_NAVIGATION)
                        == ConfigurationListener.Access.DENIED) {
                    return RangeField.message(title, "Allow ride navigation");
                }
                Plan plan = plan(energy, navigation);
                if (plan == null) return RangeField.message(title, "No course");
                return RangeField.finish(plan, reserve, link.profile());
            }
            case "battery-range":
                return RangeField.range(energy, link.profile());
            default:
                return RangeField.use(energy, capacity, link.profile());
        }
    }
}
