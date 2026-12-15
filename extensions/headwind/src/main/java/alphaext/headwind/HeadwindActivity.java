package alphaext.headwind;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.widget.SeekBar;
import android.widget.TextView;


import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;

import java.util.ArrayList;
import java.util.List;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;

/** The rain alert and field colours; opened with {@link Ui#PREVIEWS}, the field previews. */
public final class HeadwindActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private TextView now;
    private SeekBar headingSlider;
    private PreviewSlot wide;
    private PreviewSlot small;
    private PreviewSlot rainSlot;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        ui.onChange = this::render;
        previews = Ui.previews(this);
        Weather.restore(this);
        if (previews) {
            ui.title("Field previews", null);
            now = ui.text("", 0xFF757575);
            ui.column.addView(now);
            ui.section("Heading");
            headingSlider = new SeekBar(this);
            headingSlider.setMax(359);
            headingSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { render(); }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            ui.column.addView(headingSlider);
            wide = new PreviewSlot(this, ui.width, 130);
            ui.column.addView(wide.view);
            small = new PreviewSlot(this, ui.width / 2, 110);
            ui.column.addView(small.view);
            rainSlot = new PreviewSlot(this, ui.width, 130);
            ui.column.addView(rainSlot.view);
            return;
        }
        ui.title("Headwind", "Wind, temperature and rain forecast for your ride.");
        notice = ui.notice();
        ui.section("Alerts");
        ui.toggle("Rain alert", getSharedPreferences(HeadwindExtension.PREFS, MODE_PRIVATE), "rain-alert", true);
        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
        ui.footer("Weather data by Open-Meteo.com");
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, HeadwindExtension.SCOPES, false, this);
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
        getWindow().getDecorView().postDelayed(this::render, 3000);
    }

    /** The XCADEY switches Headwind needs; alerts only with the rain alert on. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.FIT);
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.LOCATION);
        needed.add(Grant.NETWORK);
        if (getSharedPreferences(HeadwindExtension.PREFS, MODE_PRIVATE).getBoolean("rain-alert", true)) {
            needed.add(Grant.ALERTS);
        }
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (!previews) {
            Ui.show(notice, ui.missing(link, needed(), this::render));
            return;
        }
        Weather.Snapshot weather = Weather.current();
        Rain rain = Weather.rain();
        long time = System.currentTimeMillis();
        // An expired forecast shows as the sample, like no forecast at all.
        if (rain != null && rain.outlook(time).kind == Rain.Kind.NONE) rain = null;
        Ui.show(now, weather == null ? "The wind fields show after the first weather update." : null);
        FieldTheme theme = FieldTheme.current(this, null, null);
        rainSlot.setDark(theme.dark);
        rainSlot.show(HeadwindExtension.rainViews(this, rain != null ? rain : HeadwindExtension.previewRain(time), time,
                rain != null && weather != null ? weather.fetchedAtMillis : time, rainSlot.width, rainSlot.height,
                theme));
        if (weather != null) {
            double preview = headingSlider.getProgress();
            wide.setDark(theme.dark);
            small.setDark(theme.dark);
            wide.show(HeadwindExtension.arrowViews(this, weather, preview, link.profile(), wide.width, wide.height,
                    theme));
            small.show(HeadwindExtension.arrowViews(this, weather, preview, link.profile(), small.width,
                    small.height, theme));
        }
    }
}
