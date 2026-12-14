package alphaext.common;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.xcadey.sdk.BikeConfiguration;
import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.LiveRideListener;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideNavigation;
import com.xcadey.sdk.RideRoute;
import com.xcadey.sdk.RideState;
import com.xcadey.sdk.RiderProfile;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeySystem;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * One host connection per app process, shared by the extension service, the settings screen and any helper
 * service. It reconnects on its own and keeps the latest snapshot of each requested scope. Acquire and release
 * on the main thread; the getters can be read from any thread.
 */
public final class HostLink implements XcadeySystem.Listener, ConfigurationListener, LiveRideListener {
    public interface Observer {
        /** Called on the main thread after any status, ride state or snapshot change. */
        void onHostChanged(HostLink link);
    }

    private static HostLink instance;

    private final XcadeySystem system;
    private final Set<Scope> scopes;
    private final boolean liveMetrics;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Observer> observers = new CopyOnWriteArrayList<>();
    private final Runnable reconnect = this::connect;
    private final Map<Scope, Access> access = new EnumMap<>(Scope.class);
    private boolean closed;

    private volatile XcadeySystem.Status status = XcadeySystem.Status.DISCONNECTED;
    private volatile RideState rideState = RideState.IDLE;
    private volatile boolean rideStateKnown;
    private volatile Boolean metricsGranted;
    private volatile RideMetrics metrics;
    private volatile RiderProfile profile;
    private volatile RidingLocation location;
    private volatile RideNavigation navigation;
    private volatile RideRoute route;
    private volatile List<BikeConfiguration> bikes;

    private HostLink(Context context, Set<Scope> scopes, boolean liveMetrics) {
        this.system = new XcadeySystem(context.getApplicationContext());
        this.scopes = scopes.isEmpty() ? EnumSet.noneOf(Scope.class) : EnumSet.copyOf(scopes);
        this.liveMetrics = liveMetrics;
    }

    /**
     * Returns the process connection, creating it on first use. Every caller in one app passes the same scopes.
     */
    public static HostLink acquire(Context context, Set<Scope> scopes, boolean liveMetrics, Observer observer) {
        if (Looper.myLooper() != Looper.getMainLooper()) throw new IllegalStateException("Main thread only");
        if (instance == null) {
            instance = new HostLink(context, scopes, liveMetrics);
            instance.observers.add(observer);
            instance.connect();
        } else {
            instance.observers.add(observer);
            observer.onHostChanged(instance);
        }
        return instance;
    }

    public void release(Observer observer) {
        observers.remove(observer);
        if (!observers.isEmpty() || closed) return;
        closed = true;
        main.removeCallbacks(reconnect);
        system.disconnect();
        if (instance == this) instance = null;
    }

    /** The SDK client, for operations such as HTTP requests and ride alerts. Main thread only. */
    public XcadeySystem system() { return system; }

    public boolean ready() { return status == XcadeySystem.Status.READY; }
    public XcadeySystem.Status status() { return status; }
    public RideState rideState() { return rideState; }
    public boolean riding() { return rideState != RideState.IDLE; }
    /** False until the host has reported the ride state on this connection. */
    public boolean rideStateKnown() { return rideStateKnown; }
    public RideMetrics metrics() { return metrics; }
    public Boolean metricsGranted() { return metricsGranted; }
    public RiderProfile profile() { return profile; }
    public RidingLocation location() { return location; }
    public RideNavigation navigation() { return navigation; }
    public RideRoute route() { return route; }
    /** The saved bikes, or null until the host sends them. */
    public List<BikeConfiguration> bikes() { return bikes; }

    /** Null until the host answers for that scope. */
    public synchronized Access access(Scope scope) { return access.get(scope); }

    private void connect() {
        if (closed) return;
        if (liveMetrics && !scopes.isEmpty()) {
            system.connect(this, this, EnumSet.of(LiveRideListener.Event.METRICS), this, scopes);
        } else if (liveMetrics) {
            system.connect(this, this, EnumSet.of(LiveRideListener.Event.METRICS));
        } else if (!scopes.isEmpty()) {
            system.connectConfiguration(this, this, scopes);
        } else {
            system.connect(this);
        }
    }

    private void changed() {
        for (Observer observer : observers) observer.onHostChanged(this);
    }

    @Override
    public void onStatus(XcadeySystem.Status next) {
        status = next;
        if (next != XcadeySystem.Status.READY) rideStateKnown = false;
        main.removeCallbacks(reconnect);
        if (!closed) {
            switch (next) {
                case DISCONNECTED:
                case UNAVAILABLE:
                case BUSY:
                    main.postDelayed(reconnect, 5_000);
                    break;
                case NOT_ENABLED:
                    // The rider may enable the extension later in Ride extensions.
                    main.postDelayed(reconnect, 30_000);
                    break;
                default:
                    break;
            }
        }
        changed();
    }

    @Override
    public void onRideState(RideState state) {
        rideState = state == null ? RideState.IDLE : state;
        rideStateKnown = state != null;
        changed();
    }

    @Override
    public void onAccess(boolean granted) {
        metricsGranted = granted;
        if (!granted) metrics = null;
        changed();
    }

    @Override
    public void onMetrics(RideMetrics next) {
        metrics = next;
        changed();
    }

    @Override
    public void onAccess(Scope scope, Access value) {
        synchronized (this) {
            access.put(scope, value);
        }
        if (value != Access.GRANTED) {
            switch (scope) {
                case RIDER_PROFILE: profile = null; break;
                case RIDING_LOCATION: location = null; break;
                case RIDE_NAVIGATION: navigation = null; break;
                case RIDE_ROUTE: route = null; break;
                case BIKES: bikes = null; break;
                default: break;
            }
        }
        changed();
    }

    @Override
    public void onRiderProfile(RiderProfile next) {
        profile = next;
        changed();
    }

    @Override
    public void onRidingLocation(RidingLocation next) {
        location = next;
        changed();
    }

    @Override
    public void onRideNavigation(RideNavigation next) {
        navigation = next;
        changed();
    }

    @Override
    public void onBikes(List<BikeConfiguration> next) {
        bikes = next;
        changed();
    }

    @Override
    public void onRideRoute(RideRoute next) {
        route = next;
        changed();
    }
}
