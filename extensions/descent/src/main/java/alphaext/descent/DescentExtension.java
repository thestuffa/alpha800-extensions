package alphaext.descent;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideRoute;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeyExtension;

import java.util.EnumSet;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.HostLink;

public final class DescentExtension extends XcadeyExtension implements HostLink.Observer {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(ConfigurationListener.Scope.RIDE_ROUTE,
            ConfigurationListener.Scope.RIDE_NAVIGATION, ConfigurationListener.Scope.RIDING_LOCATION,
            ConfigurationListener.Scope.RIDER_PROFILE);

    private static Profile cached;

    private volatile HostLink link;

    @Override
    protected String extensionId() {
        return "next-descent";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        link = HostLink.acquire(this, SCOPES, false, this);
    }

    @Override
    public void onDestroy() {
        link.release(this);
        super.onDestroy();
    }

    @Override
    public void onHostChanged(HostLink link) {
        RidingLocation location = link.location();
        if (location != null) {
            FieldTheme.remember(this, location.coordinate().latitude(), location.coordinate().longitude());
        }
    }

    /** The profile of the selected route, rebuilt only when the host reports a different route. */
    static synchronized Profile profile(RideRoute route) {
        if (route == null) return null;
        if (cached == null || cached.route != route) cached = Profile.of(route);
        return cached;
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        if (!"descent-ahead".equals(fieldId)) return null;
        int width = FieldCanvas.width(config);
        int height = FieldCanvas.height(config);
        HostLink current = link;
        RidingLocation location = current == null ? null : current.location();
        FieldTheme theme = location == null ? FieldTheme.current(this, null, null)
                : FieldTheme.current(this, location.coordinate().latitude(), location.coordinate().longitude());
        if (config.isPreview()) {
            Profile sample = Profile.sample();
            return FieldValue.graphic(Graph.descent(this, sample, 6_000.0, null, width, height, theme));
        }
        if (current == null) return null;
        Profile profile = profile(current.route());
        if (profile == null) {
            String reason = current.access(ConfigurationListener.Scope.RIDE_ROUTE)
                    == ConfigurationListener.Access.GRANTED ? "No route selected" : "Allow route access";
            return FieldValue.graphic(Graph.message(this, reason, "", width, height, theme));
        }
        Double progress = profile.progress(current.navigation(), current.location());
        return FieldValue.graphic(Graph.descent(this, profile, progress, current.profile(), width, height, theme));
    }
}
