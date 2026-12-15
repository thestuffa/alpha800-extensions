package alphaext.service;

import android.os.SystemClock;

import com.xcadey.sdk.BikeConfiguration;
import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.FitField;
import com.xcadey.sdk.FitRideWriter;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeyExtension;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.Units;

/**
 * Counts ride hours per bike and shows what is due for service: a reminder when a ride starts and the Next
 * service field. Declaring a FIT writer keeps the service bound for the whole ride, so the ride's time is
 * counted even when the field is not on screen.
 */
public final class ServiceExtension extends XcadeyExtension implements HostLink.Observer {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(ConfigurationListener.Scope.BIKES,
            ConfigurationListener.Scope.RIDER_PROFILE, ConfigurationListener.Scope.RIDING_LOCATION);
    private static final int ALERT_MS = 10_000;
    private static final long SAVE_EVERY_MS = 30_000;
    private static final FitField FIT_BIKE_HOURS = new FitField(0, FitField.Type.FLOAT32, "bike_hours", "h");
    private static final FitField FIT_DUE = new FitField(1, FitField.Type.UINT8, "services_due", "count");

    /** The latest alert and its result, for the settings screen. */
    static volatile String lastAlert;

    private volatile HostLink link;
    private FitRideWriter fit;
    private long savedAt;
    private long fitAt;
    private String lastSeen;

    @Override
    protected String extensionId() {
        return "service-tracker";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        link = HostLink.acquire(this, SCOPES, true, this);
    }

    @Override
    public void onDestroy() {
        Store.save(this);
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
        RidingLocation location = link.location();
        if (location != null) {
            FieldTheme.remember(this, location.coordinate().latitude(), location.coordinate().longitude());
        }
        Ledger ledger = Store.get(this);
        boolean important = track(link, ledger);
        long now = SystemClock.elapsedRealtime();
        if (important || now - savedAt >= SAVE_EVERY_MS) {
            savedAt = now;
            Store.save(this);
        }
        if (fit != null && now - fitAt >= 60_000) writeSession();
    }

    /**
     * Follows the ride: starts counting on the active bike and warns about due service, adds the timer and distance,
     * and leaves the ride pending when it ends. Returns true when something worth saving at once changed.
     */
    private boolean track(HostLink link, Ledger ledger) {
        List<BikeConfiguration> bikes = link.bikes();
        String seen = link.status() + " bikes " + (bikes == null ? "none" : bikes.size()) + " state "
                + (link.rideStateKnown() ? link.rideState() : "unknown") + " counting "
                + (ledger.current != null);
        if (!seen.equals(lastSeen)) {
            lastSeen = seen;
            android.util.Log.i("ServiceTracker", seen);
        }
        if (!link.ready() || bikes == null) return false;
        long nowMillis = System.currentTimeMillis();
        ledger.update(Store.infos(bikes), nowMillis);
        if (!link.rideStateKnown()) return false;
        if (link.riding()) {
            // The ride's start time tells it from the last one, whose end the extension may have missed.
            RideMetrics metrics = link.metrics();
            Double total = metrics == null ? null : metrics.get(RideMetrics.Metric.TOTAL_ELAPSED_SECONDS);
            if (total == null) return false;
            long now = metrics.sampledAtMillis() > 0 ? metrics.sampledAtMillis() : nowMillis;
            boolean started = ledger.rideStarted(now - Math.round(total * 1000));
            Double seconds = metrics.get(RideMetrics.Metric.ELAPSED_SECONDS);
            Double meters = metrics.get(RideMetrics.Metric.DISTANCE_METERS);
            ledger.rideProgress(seconds == null ? 0 : seconds, meters == null ? 0 : meters);
            if (started) alertDue(link, ledger, nowMillis);
            return started;
        }
        if (ledger.current != null) {
            ledger.rideEnded();
            return true;
        }
        return false;
    }

    private void alertDue(HostLink link, Ledger ledger, long nowMillis) {
        if (!Store.prefs(this).getBoolean("start-alert", true)) return;
        List<Ledger.Status> due = ledger.due(ledger.riding(), nowMillis);
        String title = Ledger.alertTitle(due);
        if (title == null) return;
        link.system().showRideAlert("service", title, Ledger.alertDetail(due, Units.imperialDistance(link.profile())),
                ALERT_MS, result -> {
                    Grants.result(this, Grant.ALERTS, result);
                    lastAlert = title + ": " + result.status();
                    android.util.Log.i("ServiceTracker", "Alert " + lastAlert);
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

    /** Hours counted on the ride's bike, this ride included, and how many items are due, in the ride summary. */
    private void writeSession() {
        FitRideWriter writer = fit;
        if (writer == null) return;
        fitAt = SystemClock.elapsedRealtime();
        Ledger ledger = Store.get(this);
        Ledger.Bike bike = ledger.riding();
        if (bike == null) return;
        long now = System.currentTimeMillis();
        writer.writeSession(Arrays.asList(
                FIT_BIKE_HOURS.value(ledger.counter(bike, Ledger.Unit.HOURS, now)),
                FIT_DUE.value(ledger.due(bike, now).size())), result -> {});
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        if (!"next-service".equals(fieldId)) return null;
        HostLink current = link;
        RidingLocation location = current == null ? null : current.location();
        FieldTheme theme = location == null ? FieldTheme.current(this, null, null)
                : FieldTheme.current(this, location.coordinate().latitude(), location.coordinate().longitude());
        boolean imperial = current != null && Units.imperialDistance(current.profile());
        int width = FieldCanvas.width(config), height = FieldCanvas.height(config);
        if (config.isPreview()) {
            return FieldValue.graphic(ServiceField.views(this, ServiceField.sample(), null, imperial, width, height,
                    theme));
        }
        Ledger ledger = Store.get(this);
        Ledger.Bike bike = ledger.riding();
        String message = null;
        Ledger.Status worst = null;
        if (current == null || current.bikes() == null) {
            message = current != null && current.access(ConfigurationListener.Scope.BIKES)
                    == ConfigurationListener.Access.DENIED ? "Allow bike access" : "Waiting for bikes";
        } else if (bike == null) {
            message = "No bike selected";
        } else {
            List<Ledger.Status> list = ledger.statuses(bike, System.currentTimeMillis());
            if (list.isEmpty()) message = "No service items";
            else worst = list.get(0);
        }
        return FieldValue.graphic(ServiceField.views(this, worst, message, imperial, width, height, theme));
    }
}
