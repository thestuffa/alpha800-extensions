package alphaext.common;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.XcadeySystem;

/** Short explanations of the host connection for the extensions' settings screens. */
public final class StatusText {
    private StatusText() {}

    public static String connection(HostLink link) {
        XcadeySystem.Status status = link.status();
        switch (status) {
            case READY: return "Connected to the bike computer.";
            case CONNECTING: return "Connecting to the bike computer…";
            case NOT_ENABLED:
                return "Not enabled yet. On the Alpha800 open Extensions → Ride extensions, enable this "
                        + "extension and allow what it asks for.";
            case INCOMPATIBLE: return "This bike computer app is too old for this extension.";
            default: return "Bike computer app unavailable (" + status + "). Retrying…";
        }
    }

    /** "granted", "not allowed", "unavailable" or "waiting". */
    public static String access(HostLink link, ConfigurationListener.Scope scope) {
        ConfigurationListener.Access access = link.access(scope);
        if (access == null) return "waiting";
        switch (access) {
            case GRANTED: return "allowed";
            case DENIED: return "not allowed";
            default: return "unavailable";
        }
    }
}
