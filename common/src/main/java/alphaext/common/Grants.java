package alphaext.common;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.xcadey.sdk.ConfigurationListener.Access;
import com.xcadey.sdk.ConfigurationListener.Scope;
import com.xcadey.sdk.MapOverlayChange;
import com.xcadey.sdk.OperationResult;
import com.xcadey.sdk.XcadeySystem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The switches an extension needs in XCADEY's Extensions → Ride extensions page, and which are still off.
 * The host reports some of them directly. Alerts and map controls are checked with calls that change nothing.
 * Network, overlays and FIT writing are learned from the extension's own calls.
 */
public final class Grants {
    /** XCADEY's switches, in the order its page lists them. */
    public enum Grant {
        LIVE_METRICS("Live metrics, laps and ride page", "LIVE_RIDE"),
        FIT("Writing FIT developer data", "FIT"),
        RIDER_PROFILE("Rider profile", "RIDER_PROFILE"),
        BIKES("Saved bikes", "BIKES"),
        LOCATION("Ride location", "LOCATION"),
        NAVIGATION("Ride navigation, routes and map zoom", "NAVIGATION"),
        MAP("Map controls and overlays", "MAP"),
        OVERLAYS("Installing offline map overlays", "OFFLINE_OVERLAYS"),
        NETWORK("Network requests", "NETWORK"),
        ALERTS("Alerts, sounds and notifications", "REMINDERS");

        public final String label;
        /** The permission ID declared in extension_info.xml (XCADEY protocol 1.60). */
        public final String id;

        Grant(String label, String id) {
            this.label = label;
            this.id = id;
        }
    }

    private static final String PREFS = "grants";
    private static final long FIT_WAIT_MS = 30_000;

    private Grants() {}

    /** True or false once known, null while unknown. */
    public static Boolean on(Context context, HostLink link, Grant grant) {
        switch (grant) {
            case LIVE_METRICS: return link.metricsGranted();
            case RIDER_PROFILE: return scope(link, Scope.RIDER_PROFILE);
            case BIKES: return scope(link, Scope.BIKES);
            case LOCATION: return scope(link, Scope.RIDING_LOCATION);
            case NAVIGATION: {
                Boolean route = scope(link, Scope.RIDE_ROUTE);
                Boolean navigation = scope(link, Scope.RIDE_NAVIGATION);
                if (Boolean.FALSE.equals(route) || Boolean.FALSE.equals(navigation)) return false;
                return route != null ? route : navigation;
            }
            default: {
                SharedPreferences prefs = prefs(context);
                return prefs.contains(grant.name()) ? prefs.getBoolean(grant.name(), false) : null;
            }
        }
    }

    private static Boolean scope(HostLink link, Scope scope) {
        Access access = link.access(scope);
        return access == null ? null : access == Access.GRANTED;
    }

    /** The needed switches known to be off, in XCADEY's order. */
    public static List<Grant> off(Context context, HostLink link, List<Grant> needed) {
        List<Grant> off = new ArrayList<>();
        for (Grant grant : Grant.values()) {
            if (needed.contains(grant) && Boolean.FALSE.equals(on(context, link, grant))) off.add(grant);
        }
        return off;
    }

    /** Records what a call that needs this switch answered. Other answers say nothing about the switch. */
    public static void result(Context context, Grant grant, OperationResult result) {
        if (result.status() == OperationResult.Status.OK) set(context, grant, true);
        else if (result.status() == OperationResult.Status.DENIED) set(context, grant, false);
    }

    public static void set(Context context, Grant grant, boolean on) {
        SharedPreferences prefs = prefs(context);
        if (!prefs.contains(grant.name()) || prefs.getBoolean(grant.name(), false) != on) {
            prefs.edit().putBoolean(grant.name(), on).apply();
        }
    }

    /**
     * Checks alerts and map controls with calls that change nothing, one after the other (the host answers BUSY
     * to a second call while the first is running). Main thread, host ready.
     */
    public static void check(Context context, HostLink link, List<Grant> needed, Runnable done) {
        Context app = context.getApplicationContext();
        XcadeySystem system = link.system();
        Runnable map = () -> {
            if (!needed.contains(Grant.MAP)) return;
            system.updateMapOverlays(Collections.singletonList(MapOverlayChange.remove("alphaext-check")), result -> {
                checked(app, Grant.MAP, result);
                done.run();
            });
        };
        if (needed.contains(Grant.ALERTS)) {
            system.clearRideAlert("alphaext-check", result -> {
                checked(app, Grant.ALERTS, result);
                done.run();
                map.run();
            });
        } else {
            map.run();
        }
    }

    /**
     * Records a check call's answer. The host checks the switch before the ride state, so INVALID_STATE (outside a
     * ride) also means the switch is on. Without this, an old DENIED would stay until the next ride.
     */
    static void checked(Context context, Grant grant, OperationResult result) {
        if (result.status() == OperationResult.Status.INVALID_STATE) set(context, grant, true);
        else result(context, grant, result);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * FIT writing: the host only starts a FIT writer when it's allowed. Call {@link #started} from startFit and
     * {@link #recording} on each ride state change; a recording ride without a writer means the switch is off.
     */
    public static final class FitWatch {
        private final Context context;
        private final Handler main = new Handler(Looper.getMainLooper());
        private final Runnable missing;
        private boolean recording;
        private boolean seen;

        public FitWatch(Context context) {
            this.context = context.getApplicationContext();
            this.missing = () -> set(this.context, Grant.FIT, false);
        }

        public void started() {
            seen = true;
            main.removeCallbacks(missing);
            set(context, Grant.FIT, true);
        }

        /** True while a ride is recorded or paused. */
        public void recording(boolean now) {
            if (now == recording) return;
            recording = now;
            main.removeCallbacks(missing);
            if (now && !seen) main.postDelayed(missing, FIT_WAIT_MS);
            if (!now) seen = false;
        }
    }
}
