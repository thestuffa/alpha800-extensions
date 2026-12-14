package alphaext.headwind;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.RidingLocation;

import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.StatusText;

/** Status and a manual refresh. The fields themselves are added from the Alpha800's data page editor. */
public final class HeadwindActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private TextView status;
    private SeekBar headingSlider;
    private PreviewSlot wide;
    private PreviewSlot small;
    private PreviewSlot rainSlot;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("Headwind");
        title.setTextSize(22);
        column.addView(title);
        TextView help = new TextView(this);
        help.setText("Adds Headwind arrow, Headwind, Wind speed, Wind gusts, Air temperature, Rain forecast and "
                + "Rain in to Activity modes → Data pages → Extension fields. Allow riding location and network "
                + "access in Extensions → Ride extensions, and alerts, sounds and notifications plus writing FIT "
                + "developer data for the rain alert. Weather comes from "
                + "Open-Meteo for your position rounded to about 1 km, every 15 minutes or 3 km. The rain forecast "
                + "covers the next 6 hours, so it keeps working for a while without a connection.");
        column.addView(help);
        CheckBox rainAlert = new CheckBox(this);
        rainAlert.setText("Alert when rain is due within 30 minutes or starts during a ride");
        rainAlert.setChecked(getSharedPreferences(HeadwindExtension.PREFS, MODE_PRIVATE).getBoolean("rain-alert", true));
        rainAlert.setOnCheckedChangeListener((b, on) ->
                getSharedPreferences(HeadwindExtension.PREFS, MODE_PRIVATE).edit().putBoolean("rain-alert", on).apply());
        column.addView(rainAlert);
        Button refresh = new Button(this);
        refresh.setText("Update weather now");
        refresh.setOnClickListener(v -> {
            if (link != null) Weather.refreshIfNeeded(this, link, true);
            render();
        });
        column.addView(refresh);
        status = new TextView(this);
        status.setTextIsSelectable(true);
        status.setPadding(0, pad, 0, 0);
        column.addView(status);
        column.addView(FieldTheme.chooser(this, this::render));
        TextView label = new TextView(this);
        label.setText("Preview heading (the arrow uses the last weather)");
        label.setPadding(0, pad, 0, 0);
        column.addView(label);
        headingSlider = new SeekBar(this);
        headingSlider.setMax(359);
        headingSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { render(); }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        column.addView(headingSlider);
        int slotWidth = getResources().getDisplayMetrics().widthPixels - 2 * pad;
        wide = new PreviewSlot(this, slotWidth, 130);
        column.addView(wide.view);
        small = new PreviewSlot(this, slotWidth / 2, 110);
        column.addView(small.view);
        rainSlot = new PreviewSlot(this, slotWidth, 130);
        column.addView(rainSlot.view);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
        Weather.restore(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, HeadwindExtension.SCOPES, false, this);
    }

    @Override
    protected void onStop() {
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) {
        Heading.update(link.location());
        Weather.refreshIfNeeded(this, link, false);
        testFetch(link);
        render();
    }

    /**
     * Debug builds only: am start -n alphaext.headwind/.HeadwindActivity --ef lat 46.0 --ef lon 7.0 fetches the
     * weather for that position once connected, to try the request without riding. --ei rainIn 20 makes up a
     * shower starting in 20 minutes instead.
     */
    private void testFetch(HostLink link) {
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (!debuggable || !link.ready()) return;
        if (getIntent().hasExtra("rainIn")) {
            // --ei rainIn 20: a made-up shower starting in that many minutes, to try the alert indoors.
            int minutes = getIntent().getIntExtra("rainIn", 20);
            getIntent().removeExtra("rainIn");
            long now = System.currentTimeMillis();
            long start = now / 1000 / Rain.SLOT_S * Rain.SLOT_S;
            int wetFrom = (int) ((now / 1000 + minutes * 60L - start) / Rain.SLOT_S);
            long[] times = new long[24];
            double[] mm = new double[24];
            for (int i = 0; i < 24; i++) {
                times[i] = start + (long) i * Rain.SLOT_S;
                mm[i] = i >= wetFrom && i < wetFrom + 4 ? 0.6 : 0;
            }
            long hour = start / 3600 * 3600;
            Weather.simulate(new Rain(times, mm, new long[] {hour, hour + 3600, hour + 7200}, new int[] {70, 70, 70}));
            render();
        }
        if (!getIntent().hasExtra("lat")) return;
        Weather.fetch(this, link, getIntent().getFloatExtra("lat", 0), getIntent().getFloatExtra("lon", 0));
        getIntent().removeExtra("lat");
        status.postDelayed(this::render, 3000);
    }

    private void render() {
        if (link == null) return;
        StringBuilder s = new StringBuilder(StatusText.connection(link)).append("\n\n");
        s.append("Riding location: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDING_LOCATION));
        RidingLocation location = link.location();
        s.append(location == null ? " (no fix)" : " (fix)").append('\n');
        Double heading = Heading.degrees();
        s.append("Heading: ").append(heading == null ? "unknown"
                : String.format(Locale.ROOT, "%.0f° %s", heading, HeadwindExtension.compass(heading))).append('\n');
        Weather.Snapshot weather = Weather.current();
        s.append("Weather: ").append(weather == null ? "none yet" : HeadwindExtension.describe(weather)).append('\n');
        s.append("Last request: ").append(Weather.lastResult()).append('\n');
        Rain rain = Weather.rain();
        Rain.Outlook outlook = rain == null ? null : rain.outlook(System.currentTimeMillis());
        s.append("Rain: ").append(outlook == null ? "no forecast yet"
                : outlook.headline() + " (" + outlook.detail() + ")").append('\n');
        s.append("Last rain alert: ").append(HeadwindExtension.lastRainAlert).append('\n');
        if (weather != null && heading != null) {
            s.append(String.format(Locale.ROOT, "Headwind now: %.1f m/s", HeadwindExtension.headwind(weather, heading)));
        }
        status.setText(s);
        FieldTheme rainTheme = FieldTheme.current(this, null, null);
        rainSlot.setDark(rainTheme.dark);
        long now = System.currentTimeMillis();
        rainSlot.show(HeadwindExtension.rainViews(this, rain != null ? rain : HeadwindExtension.previewRain(now), now,
                rain != null && weather != null ? weather.fetchedAtMillis : now, rainSlot.width, rainSlot.height,
                rainTheme));
        if (weather != null) {
            double preview = headingSlider.getProgress();
            FieldTheme theme = FieldTheme.current(this, null, null);
            wide.setDark(theme.dark);
            small.setDark(theme.dark);
            wide.show(HeadwindExtension.arrowViews(this, weather, preview, link.profile(), wide.width, wide.height,
                    theme));
            small.show(HeadwindExtension.arrowViews(this, weather, preview, link.profile(), small.width,
                    small.height, theme));
        }
    }
}
