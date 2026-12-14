package alphaext.trails;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.text.InputType;
import android.text.format.DateFormat;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.os.Bundle;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.RideRoute;

import java.util.List;
import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.StatusText;

/** Status, trail downloads for the selected course, and previews of the Trail field. */
public final class TrailsActivity extends Activity
        implements HostLink.Observer, TrailStore.Listener, TrailImporter.Listener {
    private static final int PICK_FILE = 1;
    private HostLink link;
    private TrailImporter importer;
    private TextView importStatus;
    private LinearLayout packList;
    private List<TrailImport.Pack> shownPacks;
    private Button pick;
    private EditText url;
    private Button fetch;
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
        importer = TrailImporter.get(this);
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
        help.setText("Adds a Trail field to the data page editor's Extension fields: the trail you're riding "
                + "(OpenStreetMap, or your trail files below), its MTB difficulty (S0–S6, or the IMBA rating), and a warning when you ride a one-way "
                + "trail the wrong way. On the ride map, graded trails within 1.5 km are drawn in their "
                + "difficulty color: S0 green, S1 blue, S2 red, S3 black, S4+ purple, no bikes gray.\n\n"
                + "In Ride extensions allow ride location, network requests and map control; allow routes too "
                + "to download trails along a selected course before you lose signal, and alerts, sounds and "
                + "notifications plus writing FIT developer data for the trail name and junction alerts.\n\n"
                + "Next junction (another field) looks 150 m ahead along the trail you're riding and lists each way "
                + "out with an arrow, its grade and name.");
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
        android.widget.CheckBox announce = new android.widget.CheckBox(this);
        announce.setText("Show \"Trail: <name>\" for a few seconds when you ride onto a named trail (allow alerts, "
                + "sounds and notifications). The trail you're on is drawn wider on the map.");
        announce.setChecked(getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE).getBoolean("announce", true));
        announce.setOnCheckedChangeListener((v, on) ->
                getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE).edit().putBoolean("announce", on).apply());
        column.addView(announce);
        android.widget.CheckBox junctionAlert = new android.widget.CheckBox(this);
        junctionAlert.setText("Show the ways out when you get near a junction on a trail");
        junctionAlert.setChecked(getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE)
                .getBoolean("junction-alert", true));
        junctionAlert.setOnCheckedChangeListener((v, on) -> getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE)
                .edit().putBoolean("junction-alert", on).apply());
        column.addView(junctionAlert);
        addImportSection(column, pad);
        column.addView(FieldTheme.chooser(this, this::render));
        TextView label = new TextView(this);
        label.setText("\nPreview (sample trails)");
        column.addView(label);
        slots = new PreviewSlot[] {new PreviewSlot(this, slotWidth, 110), new PreviewSlot(this, slotWidth, 110),
                new PreviewSlot(this, slotWidth, 110), new PreviewSlot(this, slotWidth, 80),
                new PreviewSlot(this, slotWidth, 150)};
        for (PreviewSlot slot : slots) column.addView(slot.view);
        TextView credit = new TextView(this);
        credit.setText("\nTrail data © OpenStreetMap contributors, ODbL, rebuilt monthly into map squares of about 2 km. "
                + "Your position leaves the device only as the squares being downloaded. Imported trail files stay "
                + "on this device.");
        column.addView(credit);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
    }

    private void addImportSection(LinearLayout column, int pad) {
        TextView title = new TextView(this);
        title.setText("Your trail files");
        title.setTextSize(18);
        title.setPadding(0, pad * 2, 0, pad / 2);
        column.addView(title);
        TextView help = new TextView(this);
        help.setText("Import trail files you're allowed to use, such as your region's \"trails only\" Garmin export "
                + "(.img, or a .zip with one). Its trails are shown with the OpenStreetMap ones, colored by their "
                + "grade: easy green, intermediate blue, difficult and extreme black. A newer file of the same "
                + "region replaces the old one. A link is downloaded over the bike computer's Wi-Fi; links that "
                + "need a login don't work.");
        column.addView(help);
        packList = new LinearLayout(this);
        packList.setOrientation(LinearLayout.VERTICAL);
        column.addView(packList);
        importStatus = new TextView(this);
        importStatus.setPadding(0, pad / 2, 0, pad / 2);
        column.addView(importStatus);
        pick = new Button(this);
        pick.setText("Import a file from storage");
        pick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*");
            try {
                startActivityForResult(intent, PICK_FILE);
            } catch (RuntimeException e) {
                importStatus.setText("No file picker on this device");
            }
        });
        column.addView(pick);
        url = new EditText(this);
        url.setHint("https://… link to a .img or .zip");
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setImeOptions(EditorInfo.IME_ACTION_GO);
        url.setText(getSharedPreferences("import", MODE_PRIVATE).getString("url", ""));
        url.setOnEditorActionListener((v, action, event) -> {
            startDownload();
            return true;
        });
        column.addView(url);
        fetch = new Button(this);
        fetch.setText("Download from the link and import");
        fetch.setOnClickListener(v -> startDownload());
        column.addView(fetch);
    }

    private void startDownload() {
        String link = url.getText().toString().trim();
        if (!link.matches("(?i)https?://.+")) {
            importStatus.setText("Enter a link starting with https:// or http://");
            return;
        }
        getSharedPreferences("import", MODE_PRIVATE).edit().putString("url", link).apply();
        importer.importUrl(link);
        onImportChanged();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK_FILE && result == RESULT_OK && data != null && data.getData() != null) {
            importer.importUri(data.getData());
            onImportChanged();
        }
    }

    @Override
    public void onImportChanged() {
        boolean busy = importer.busy();
        importStatus.setText(importer.status());
        pick.setEnabled(!busy);
        fetch.setEnabled(!busy);
        showPacks();
    }

    private void showPacks() {
        List<TrailImport.Pack> packs = store.packs();
        if (packs == shownPacks) return;
        shownPacks = packs;
        packList.removeAllViews();
        if (packs.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("\nNo trail files imported.");
            packList.addView(none);
            return;
        }
        for (TrailImport.Pack pack : packs) {
            TextView text = new TextView(this);
            StringBuilder s = new StringBuilder("\n").append(pack.name).append('\n')
                    .append(String.format(Locale.ROOT, "%,d trails", pack.trails));
            Integer easy = pack.counts.get("easy"), mid = pack.counts.get("intermediate"),
                    hard = pack.counts.get("difficult"), extreme = pack.counts.get("extreme");
            s.append(String.format(Locale.ROOT, " (%,d graded)", n(easy) + n(mid) + n(hard) + n(extreme)))
                    .append(", from ").append(pack.source).append(", ")
                    .append(DateFormat.getDateFormat(this).format(new java.util.Date(pack.importedAt)));
            text.setText(s);
            packList.addView(text);
            Button delete = new Button(this);
            delete.setText("Delete " + pack.name);
            delete.setOnClickListener(v -> {
                if (importer.busy()) return;
                TrailImport.delete(TrailStore.importRoot(this), pack.id);
                store.importsChanged();
            });
            packList.addView(delete);
        }
    }

    private static int n(Integer value) { return value == null ? 0 : value; }

    @Override
    protected void onStart() {
        super.onStart();
        importer.setListener(this);
        onImportChanged();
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
        importer.setListener(null);
        store.removeListener(this);
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) { render(); }

    @Override
    public void onTrailsChanged() {
        showPacks();
        render();
    }

    private void render() {
        if (link == null) return;
        if (probe != null && link.ready()) runProbe();
        StringBuilder s = new StringBuilder(StatusText.connection(link)).append('\n');
        s.append("Ride location: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDING_LOCATION))
                .append("\nRoutes: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDE_ROUTE))
                .append("\n\nDownloaded map squares: ").append(store.cachedTiles())
                .append("\nWaiting to download: ").append(store.pendingCount())
                .append("\nLast download: ").append(store.lastResult())
                .append("\nLast trail alert: ").append(TrailsExtension.lastAlert);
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
            if (i >= samples.length) {
                slots[i].show(JunctionField.views(this, Samples.junction(), null, link.profile(), slots[i].width,
                        slots[i].height, theme));
                continue;
            }
            slots[i].show(TrailField.views(this, samples[i], null, link.profile(), slots[i].width, slots[i].height,
                    theme));
        }
    }
}
