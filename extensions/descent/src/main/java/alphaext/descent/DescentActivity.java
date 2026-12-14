package alphaext.descent;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.RideRoute;

import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.StatusText;

/** Status and a preview of both fields for the selected route, or a sample route when none is selected. */
public final class DescentActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private TextView status;
    private SeekBar position;
    private PreviewSlot descentSlot;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        int slotWidth = getResources().getDisplayMetrics().widthPixels - 2 * pad;
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("Next Descent");
        title.setTextSize(22);
        column.addView(title);
        TextView help = new TextView(this);
        help.setText("Adds Next descent to the data page editor's Extension fields: the next downhill on the "
                + "course within 10 km, with its drop, length, steepest grade and tight turns. Allow ride navigation "
                + "and routes, ride location and rider profile in Ride extensions. Choose a course before the ride; "
                + "the preview below uses it, or a sample route.");
        column.addView(help);
        status = new TextView(this);
        status.setPadding(0, pad, 0, pad);
        column.addView(status);
        column.addView(FieldTheme.chooser(this, this::render));
        TextView label = new TextView(this);
        label.setText("Preview position along the route");
        column.addView(label);
        position = new SeekBar(this);
        position.setMax(1000);
        position.setProgress(380);
        position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { render(); }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        column.addView(position);
        descentSlot = new PreviewSlot(this, slotWidth, 170);
        column.addView(descentSlot.view);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, DescentExtension.SCOPES, false, this);
        render();
    }

    @Override
    protected void onStop() {
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) {
        render();
    }

    private void render() {
        if (link == null) return;
        RideRoute route = link.route();
        Profile profile = DescentExtension.profile(route);
        StringBuilder s = new StringBuilder(StatusText.connection(link)).append('\n');
        s.append("Routes and navigation: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDE_ROUTE))
                .append("\nRide location: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDING_LOCATION))
                .append("\nRider profile: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDER_PROFILE))
                .append('\n');
        if (profile == null) {
            s.append("Route: none selected; showing a sample route");
            profile = Profile.sample();
        } else {
            s.append(String.format(Locale.ROOT, "Route: %s, %d points, %.1f km, elevation %s, climbing %.0f m",
                    route.name(), profile.distance.length, profile.total / 1000,
                    profile.elevation == null ? "missing" : "yes",
                    profile.elevation == null ? 0 : profile.ascent(0, profile.total)));
        }
        status.setText(s);
        double at = profile.total * position.getProgress() / 1000.0;
        FieldTheme theme = FieldTheme.current(this, null, null);
        descentSlot.setDark(theme.dark);
        descentSlot.show(Graph.descent(this, profile, at, link.profile(), descentSlot.width, descentSlot.height,
                theme));
    }
}
