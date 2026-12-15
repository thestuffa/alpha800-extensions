package alphaext.service;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Paint;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import com.xcadey.sdk.BikeConfiguration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;
import alphaext.common.Units;

/** The service items of each bike, the reminder and field colours; with {@link Ui#PREVIEWS}, the field preview. */
public final class ServiceActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private Spinner bikePicker;
    private TextView bikeSummary;
    private LinearLayout items;
    private PreviewSlot preview;
    private final List<String> bikeIds = new ArrayList<>();
    private String shownBikeId;
    private String shown;
    private int pad;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        ui.onChange = this::render;
        pad = ui.pad;
        previews = Ui.previews(this);
        if (previews) {
            ui.title("Field previews", "Next service");
            preview = new PreviewSlot(this, ui.width, 110);
            ui.column.addView(preview.view);
            return;
        }
        ui.title("Service Tracker", "Ride hours per bike, with a reminder when something is due.");
        notice = ui.notice();
        ui.section("Service");
        bikePicker = new Spinner(this);
        bikePicker.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (position < bikeIds.size()) shownBikeId = bikeIds.get(position);
                shown = null;
                render();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        ui.column.addView(bikePicker);
        bikeSummary = ui.text("", 0xFF757575);
        ui.column.addView(bikeSummary);
        items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        ui.column.addView(items);
        ui.section("Alerts");
        ui.toggle("Ride start reminder", Store.prefs(this), "start-alert", true);
        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, ServiceExtension.SCOPES, true, this);
        render();
    }

    @Override
    protected void onStop() {
        Store.save(this);
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) {
        List<BikeConfiguration> bikes = link.bikes();
        Ledger ledger = Store.get(this);
        if (bikes != null) ledger.update(Store.infos(bikes), System.currentTimeMillis());
        // The host unbinds the extension as a ride ends, often before it hears the end: notice it here.
        if (link.ready() && link.rideStateKnown() && !link.riding() && ledger.current != null) {
            ledger.rideEnded();
            Store.save(this);
        }
        render();
    }

    private boolean imperial() {
        return link != null && Units.imperialDistance(link.profile());
    }

    /** The XCADEY switches Service Tracker needs; alerts only with the reminder on. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.LIVE_METRICS);
        needed.add(Grant.FIT);
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.BIKES);
        needed.add(Grant.LOCATION);
        if (Store.prefs(this).getBoolean("start-alert", true)) needed.add(Grant.ALERTS);
        return needed;
    }

    private void render() {
        if (link == null) return;
        Ledger ledger = Store.get(this);
        long now = System.currentTimeMillis();
        if (previews) {
            Ledger.Bike active = ledger.active();
            List<Ledger.Status> list = active == null ? null : ledger.statuses(active, now);
            FieldTheme theme = FieldTheme.current(this, null, null);
            preview.setDark(theme.dark);
            preview.show(ServiceField.views(this, list == null || list.isEmpty() ? ServiceField.sample() : list.get(0),
                    "No service items", imperial(), preview.width, preview.height, theme));
            return;
        }
        Ui.show(notice, ui.missing(link, needed(), this::render));

        // Bike choice: the active bike first time round.
        List<String> ids = new ArrayList<>(ledger.bikes.keySet());
        if (!ids.equals(bikeIds)) {
            bikeIds.clear();
            bikeIds.addAll(ids);
            List<String> names = new ArrayList<>();
            for (Ledger.Bike bike : ledger.bikes.values()) {
                String name = bike.name == null || bike.name.isEmpty() ? "Bike" : bike.name;
                names.add(bike.active ? name + " (active)" : name);
            }
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            bikePicker.setAdapter(adapter);
            Ledger.Bike active = ledger.active();
            if (shownBikeId == null && active != null) shownBikeId = active.id;
            int at = shownBikeId == null ? -1 : bikeIds.indexOf(shownBikeId);
            if (at >= 0) bikePicker.setSelection(at);
        }
        Ledger.Bike bike = shownBikeId == null ? null : ledger.bikes.get(shownBikeId);
        if (bike == null && !bikeIds.isEmpty()) bike = ledger.bikes.get(bikeIds.get(0));
        bikePicker.setVisibility(bikeIds.size() > 1 ? View.VISIBLE : View.GONE);

        // Rebuild the rows only when something shown changed: the host updates once a second during a ride.
        StringBuilder sig = new StringBuilder(String.valueOf(imperial()));
        if (bike != null) {
            sig.append(bike.id).append(bike.name).append(bike.odometer).append(Math.round(bike.seconds / 360));
            for (Ledger.Item item : bike.items.values()) {
                Ledger.Status st = ledger.status(bike, item, now);
                sig.append(item.on).append(item.interval).append(st.usage(imperial()));
            }
        }
        if (sig.toString().equals(shown)) return;
        shown = sig.toString();

        items.removeAllViews();
        if (bike == null) {
            bikeSummary.setText("");
            return;
        }
        String total = Ledger.amount(ledger.counter(bike, Ledger.Unit.HOURS, now), Ledger.Unit.HOURS, false, true);
        if (bike.odometer != null) total += " · " + Ledger.amount(Ledger.km(bike), Ledger.Unit.KM, imperial(), true);
        bikeSummary.setText(bikeIds.size() > 1 ? total
                : (bike.name == null || bike.name.isEmpty() ? "Bike" : bike.name) + " · " + total);
        for (Ledger.Item item : bike.items.values()) items.addView(row(ledger, bike, item, now));
    }

    private View row(Ledger ledger, Ledger.Bike bike, Ledger.Item item, long now) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, pad / 3, 0, pad / 3);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        CheckBox on = new CheckBox(this);
        on.setText(item.kind.name);
        on.setChecked(item.on);
        on.setOnCheckedChangeListener((button, checked) -> {
            item.on = checked;
            changed();
        });
        top.addView(on, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (item.on) {
            Button done = new Button(this);
            done.setText("Serviced");
            done.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(item.kind.name)
                    .setMessage("Mark it serviced now? Its counter goes back to 0.")
                    .setPositiveButton("Serviced", (d, w) -> {
                        ledger.setUsed(bike, item, 0, System.currentTimeMillis());
                        changed();
                    })
                    .setNegativeButton("Cancel", null)
                    .show());
            top.addView(done);
        }
        row.addView(top);
        Ledger.Status st = ledger.status(bike, item, now);
        TextView usage = new TextView(this);
        usage.setPadding(pad * 2, 0, 0, 0);
        if (item.on) {
            usage.setText(st.usage(imperial()));
            FieldTheme light = FieldTheme.LIGHT;
            usage.setTextColor(st.due() ? light.warning : st.soon() ? 0xFFE65100 : light.text);
            usage.setPaintFlags(usage.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        } else {
            usage.setText("every " + Ledger.amount(item.interval, item.kind.unit, imperial(), true));
            usage.setTextColor(FieldTheme.LIGHT.muted);
        }
        usage.setOnClickListener(v -> edit(ledger, bike, item));
        row.addView(usage);
        return row;
    }

    /** Interval and use since the last service, in the item's unit (miles for distance in imperial units). */
    private void edit(Ledger ledger, Ledger.Bike bike, Ledger.Item item) {
        boolean miles = item.kind.unit == Ledger.Unit.KM && imperial();
        double factor = miles ? 1 / Ledger.KM_PER_MILE : 1;
        String unit = item.kind.unit == Ledger.Unit.HOURS ? "hours" : item.kind.unit == Ledger.Unit.DAYS ? "days"
                : miles ? "miles" : "km";
        LinearLayout form = new LinearLayout(this);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(pad * 2, pad, pad * 2, 0);
        TextView everyLabel = new TextView(this);
        everyLabel.setText("Service every (" + unit + ")");
        form.addView(everyLabel);
        EditText every = number(item.interval * factor);
        form.addView(every);
        TextView usedLabel = new TextView(this);
        usedLabel.setText("Used since the last service (" + unit + ")");
        form.addView(usedLabel);
        Ledger.Status st = ledger.status(bike, item, System.currentTimeMillis());
        EditText used = number(st.used * factor);
        form.addView(used);
        new AlertDialog.Builder(this)
                .setTitle(item.kind.name)
                .setView(form)
                .setPositiveButton("Save", (d, w) -> {
                    Double interval = parse(every), sofar = parse(used);
                    if (interval != null && interval > 0) item.interval = interval / factor;
                    if (sofar != null) ledger.setUsed(bike, item, sofar / factor, System.currentTimeMillis());
                    item.on = true;
                    changed();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private EditText number(double value) {
        EditText text = new EditText(this);
        text.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        text.setText(Math.abs(value - Math.round(value)) < 0.05 ? String.valueOf(Math.round(value))
                : String.format(Locale.ROOT, "%.1f", value));
        text.setSelectAllOnFocus(true);
        return text;
    }

    private static Double parse(EditText text) {
        try {
            return Double.parseDouble(text.getText().toString().trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private void changed() {
        Store.save(this);
        shown = null;
        items.post(this::render);
    }
}
