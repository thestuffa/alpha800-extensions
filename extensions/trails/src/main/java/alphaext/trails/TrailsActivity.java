package alphaext.trails;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.RideRoute;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.StatusText;

/** Status, trail downloads for the selected course, and previews of the Trail field. */
public final class TrailsActivity extends Activity implements HostLink.Observer, TrailStore.Listener {
    private HostLink link;
    private TrailStore store;
    private TextView status;
    private Button download;
    private PreviewSlot[] slots;
    /** Debug builds only: a URL from the "probe" intent extra, requested once through the host to time it. */
    private String probe;
    private String probeResult;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = TrailStore.get(this);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        int slotWidth = getResources().getDisplayMetrics().widthPixels - 2 * pad;
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("MTB Trails");
        title.setTextSize(22);
        column.addView(title);
        TextView help = new TextView(this);
        help.setText("Adds a Trail field to the data page editor's Extension fields: the OpenStreetMap trail you're "
                + "riding, its MTB difficulty (S0–S6, or the IMBA rating), and a warning when you ride a one-way "
                + "trail the wrong way. On the ride map, graded trails within 1.5 km are drawn in their "
                + "difficulty color: S0 green, S1 blue, S2 red, S3 black, S4+ purple, no bikes gray.\n\n"
                + "In Ride extensions allow ride location, network requests and map control; allow routes too "
                + "to download trails along a selected course before you lose signal.");
        column.addView(help);
        status = new TextView(this);
        status.setPadding(0, pad, 0, pad / 2);
        column.addView(status);
        download = new Button(this);
        download.setText("Download trails along the course");
        download.setOnClickListener(v -> {
            if (link != null) store.prefetchAgain(link.route());
        });
        column.addView(download);
        Button clear = new Button(this);
        clear.setText("Delete downloaded trails");
        clear.setOnClickListener(v -> store.clearCache());
        column.addView(clear);
        column.addView(FieldTheme.chooser(this, this::render));
        TextView label = new TextView(this);
        label.setText("\nPreview (sample trails)");
        column.addView(label);
        slots = new PreviewSlot[] {new PreviewSlot(this, slotWidth, 110), new PreviewSlot(this, slotWidth, 110),
                new PreviewSlot(this, slotWidth, 110), new PreviewSlot(this, slotWidth, 80)};
        for (PreviewSlot slot : slots) column.addView(slot.view);
        TextView credit = new TextView(this);
        credit.setText("\nTrail data © OpenStreetMap contributors, ODbL, rebuilt monthly into map squares of about 2 km. "
                + "Your position leaves the device only as the squares being downloaded.");
        column.addView(credit);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
    }

    @Override
    protected void onStart() {
        super.onStart();
        store.addListener(this);
        link = HostLink.acquire(this, TrailsExtension.SCOPES, false, this);
        store.attach(link);
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        probe = debuggable ? getIntent().getStringExtra("probe") : null;
        probeResult = null;
        render();
    }

    private void runProbe() {
        String url = probe;
        probe = null;
        probeResult = "Probe running: " + url;
        long start = SystemClock.elapsedRealtime();
        link.system().makeHttpRequest("GET", url, null, null, false, result -> {
            long ms = SystemClock.elapsedRealtime() - start;
            probeResult = "Probe " + url + "\n→ " + result.status() + ", HTTP " + result.httpStatusCode() + ", "
                    + (result.httpBody() == null ? 0 : result.httpBody().length) + " bytes, " + ms + " ms";
            android.util.Log.i("TrailsProbe", probeResult.replace('\n', ' '));
            render();
        });
    }

    @Override
    protected void onStop() {
        store.removeListener(this);
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) { render(); }

    @Override
    public void onTrailsChanged() { render(); }

    private void render() {
        if (link == null) return;
        if (probe != null && link.ready()) runProbe();
        StringBuilder s = new StringBuilder(StatusText.connection(link)).append('\n');
        s.append("Ride location: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDING_LOCATION))
                .append("\nRoutes: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDE_ROUTE))
                .append("\n\nDownloaded map squares: ").append(store.cachedTiles())
                .append("\nWaiting to download: ").append(store.pendingCount())
                .append("\nLast download: ").append(store.lastResult());
        RideRoute route = link.route();
        if (route == null) {
            s.append("\n\nNo course selected.");
            download.setEnabled(false);
        } else {
            int total = store.tilesAlong(route);
            int missing = store.missingAlong(route);
            s.append("\n\nCourse: ").append(route.name()).append(", ").append(total).append(" map squares, ")
                    .append(missing == 0 ? "all downloaded" : missing + " not downloaded yet");
            download.setEnabled(missing > 0 && link.ready());
        }
        if (probeResult != null) s.append("\n\n").append(probeResult);
        status.setText(s);
        Matcher.Match[] samples = {Samples.onTrail(), Samples.wrongWay(), Samples.imba(), Samples.offTrail()};
        FieldTheme theme = FieldTheme.current(this, null, null);
        for (int i = 0; i < slots.length; i++) {
            slots[i].setDark(theme.dark);
            slots[i].show(TrailField.views(this, samples[i], null, link.profile(), slots[i].width, slots[i].height,
                    theme));
        }
    }
}
