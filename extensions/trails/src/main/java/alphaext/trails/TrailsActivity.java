package alphaext.trails;

import android.app.Activity;
import android.Manifest;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.text.InputType;
import android.text.format.DateFormat;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.xcadey.sdk.RideRoute;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;

/** Alerts, trail sources and field colours; opened with {@link Ui#PREVIEWS}, the field previews. */
public final class TrailsActivity extends Activity
        implements HostLink.Observer, TrailStore.Listener, TrailImporter.Listener, TrailLayer.Listener {
    private static final int PICK_FILE = 1;
    private static final int READ_STORAGE = 2;
    private HostLink link;
    private TrailImporter importer;
    private TrailStore store;
    private TrailLayer layer;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private LinearLayout sources;
    private String shownSources;
    private Button course;
    private Button importButton;
    private PreviewSlot[] slots;
    /** Debug builds only: a URL from the "probe" intent extra, requested once through the host to time it. */
    private String probe;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        store = TrailStore.get(this);
        layer = TrailLayer.get(this);
        importer = TrailImporter.get(this);
        ui = new Ui(this);
        ui.onChange = this::render;
        previews = Ui.previews(this);
        if (previews) {
            ui.title("Field previews", "Sample trails");
            slots = new PreviewSlot[] {new PreviewSlot(this, ui.width, 110), new PreviewSlot(this, ui.width, 110),
                    new PreviewSlot(this, ui.width, 110), new PreviewSlot(this, ui.width, 80),
                    new PreviewSlot(this, ui.width, 150)};
            for (PreviewSlot slot : slots) ui.column.addView(slot.view);
            return;
        }
        ui.title("MTB Trails", "Trail name, difficulty and junctions while you ride, and trails on the map.");
        notice = ui.notice();

        ui.section("Alerts");
        ui.toggle("Trail name alert", getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE), "announce", true);
        ui.toggle("Junction alert", getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE), "junction-alert",
                true);

        ui.section("Trail sources");
        sources = new LinearLayout(this);
        sources.setOrientation(LinearLayout.VERTICAL);
        ui.column.addView(sources);
        course = ui.button("Download trails for this course", () -> {
            if (link != null) store.prefetchAgain(link.route());
        });
        importButton = ui.button("Import trail file", this::chooseImport);

        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
        ui.footer("Trail data © OpenStreetMap contributors");
    }

    private void chooseImport() {
        new AlertDialog.Builder(this)
                .setTitle("Import trail file")
                .setItems(new String[] {"From storage", "From a link"}, (d, which) -> {
                    if (which == 0) pickFile();
                    else askLink();
                })
                .show();
    }

    /** Asks once for storage access, to list the trail files in Download. */
    private void pickFile() {
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.READ_EXTERNAL_STORAGE}, READ_STORAGE);
            return;
        }
        showFiles();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == READ_STORAGE) showFiles();
    }

    /** The trail files copied over USB; "Other file…" opens the system picker where the firmware has one. */
    private void showFiles() {
        List<File> files = TrailFiles.in(Arrays.asList(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
                Environment.getExternalStorageDirectory()));
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        boolean hasPicker = picker.resolveActivity(getPackageManager()) != null;
        if (files.isEmpty()) {
            if (hasPicker) {
                startActivityForResult(picker, PICK_FILE);
            } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                Ui.show(notice, "Allow storage access to import from Download.");
            } else {
                Ui.show(notice, "Copy a .img or .zip to Download over USB.");
            }
            return;
        }
        List<String> items = new ArrayList<>(TrailFiles.labels(files));
        if (hasPicker) items.add("Other file…");
        new AlertDialog.Builder(this)
                .setTitle("Trail files")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (which < files.size()) {
                        importer.importFile(files.get(which));
                        onImportChanged();
                    } else {
                        startActivityForResult(picker, PICK_FILE);
                    }
                })
                .show();
    }

    private void askLink() {
        EditText url = new EditText(this);
        url.setHint("https://… .img or .zip");
        url.setSingleLine(true);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        url.setText(getSharedPreferences("import", MODE_PRIVATE).getString("url", ""));
        new AlertDialog.Builder(this)
                .setTitle("Import from a link")
                .setView(url)
                .setPositiveButton("Import", (d, w) -> {
                    String link = url.getText().toString().trim();
                    if (!link.matches("(?i)https?://.+")) {
                        Ui.show(notice, "Enter a link starting with https://");
                        return;
                    }
                    getSharedPreferences("import", MODE_PRIVATE).edit().putString("url", link).apply();
                    importer.importUrl(link);
                    onImportChanged();
                })
                .setNegativeButton("Cancel", null)
                .show();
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
    public void onImportChanged() { render(); }

    @Override
    public void onLayerChanged() { render(); }

    /** One row per source, rebuilt only when something it shows changed. */
    private void showSources(RideRoute route) {
        boolean osm = store.osmOn();
        long bytes = store.cachedBytes();
        boolean downloading = osm && store.pendingCount() > 0;
        List<TrailImport.Pack> packs = store.packs();
        StringBuilder sig = new StringBuilder().append(osm).append(bytes / 100_000).append(downloading);
        for (TrailImport.Pack pack : packs) sig.append(pack.id).append(store.packOn(pack.id));
        if (sig.toString().equals(shownSources)) return;
        shownSources = sig.toString();
        sources.removeAllViews();
        String line = downloading ? "Downloading…"
                : bytes > 0 ? String.format(Locale.ROOT, "%.1f MB offline", bytes / 1e6) : null;
        sources.addView(ui.item("OpenStreetMap", line, osm, (b, on) -> store.setSource("osm", on),
                bytes > 0 ? "Delete the downloaded OpenStreetMap trails?" : null,
                bytes > 0 ? store::clearCache : null));
        for (TrailImport.Pack pack : packs) {
            String sub = String.format(Locale.ROOT, "%,d trails · %s", pack.trails,
                    DateFormat.getDateFormat(this).format(new java.util.Date(pack.importedAt)));
            sources.addView(ui.item(pack.name, sub, store.packOn(pack.id), (b, on) -> store.setSource(pack.id, on),
                    "Delete " + pack.name + "?", () -> {
                        if (importer.busy()) return;
                        TrailImport.delete(TrailStore.importRoot(this), pack.id);
                        getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE).edit()
                                .remove("source." + pack.id).apply();
                        store.importsChanged();
                    }));
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        importer.setListener(this);
        store.addListener(this);
        layer.addListener(this);
        link = HostLink.acquire(this, TrailsExtension.SCOPES, false, this);
        store.attach(link);
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        probe = debuggable && !previews ? getIntent().getStringExtra("probe") : null;
        render();
    }

    private void runProbe() {
        String url = probe;
        probe = null;
        long start = SystemClock.elapsedRealtime();
        link.system().makeHttpRequest("GET", url, null, null, false, result -> android.util.Log.i("TrailsProbe",
                "Probe " + url + " → " + result.status() + ", HTTP " + result.httpStatusCode() + ", "
                        + (result.httpBody() == null ? 0 : result.httpBody().length) + " bytes, "
                        + (SystemClock.elapsedRealtime() - start) + " ms"));
    }

    @Override
    protected void onStop() {
        importer.setListener(null);
        store.removeListener(this);
        layer.removeListener(this);
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) {
        render();
        if (!previews && link.ready() && link.rideStateKnown() && !link.riding()) layer.refresh(link);
    }

    @Override
    public void onTrailsChanged() {
        render();
        if (!previews && link != null && link.ready() && link.rideStateKnown() && !link.riding()) {
            layer.refresh(link);
        }
    }

    /** The XCADEY switches MTB Trails needs: network only for OpenStreetMap, FIT and alerts only for alerts. */
    private List<Grant> needed() {
        SharedPreferences prefs = getSharedPreferences(TrailsExtension.PREFS, MODE_PRIVATE);
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.LOCATION);
        needed.add(Grant.NAVIGATION);
        needed.add(Grant.MAP);
        // Only XCADEY apps with offline overlays have this switch: they answer the layer's calls.
        if (link != null && Grants.on(this, link, Grant.OVERLAYS) != null) needed.add(Grant.OVERLAYS);
        if (store.osmOn()) needed.add(Grant.NETWORK);
        if (prefs.getBoolean("announce", true) || prefs.getBoolean("junction-alert", true)) {
            needed.add(Grant.FIT);
            needed.add(Grant.ALERTS);
        }
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (previews) {
            renderPreviews();
            return;
        }
        if (probe != null && link.ready()) runProbe();
        // Only what the rider has to act on, or work in progress.
        String text = ui.missing(link, needed(), this::render);
        String imported = importer.status();
        if (text == null && (importer.busy() || imported.startsWith("Import failed"))) {
            text = imported;
        }
        if (text == null) text = layer.notice();
        Ui.show(notice, text);
        importButton.setEnabled(!importer.busy());

        RideRoute route = link.route();
        showSources(route);
        boolean osm = store.osmOn();
        int missing = route == null || !osm ? 0 : store.missingAlong(route);
        course.setVisibility(missing > 0 ? android.view.View.VISIBLE : android.view.View.GONE);
        boolean downloading = store.pendingCount() > 0;
        course.setEnabled(!downloading && link.ready());
        course.setText(downloading ? "Downloading trails…" : "Download trails for " + routeName(route));
    }

    private static String routeName(RideRoute route) {
        return route == null || route.name() == null || route.name().isEmpty() ? "this course" : route.name();
    }

    private void renderPreviews() {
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
