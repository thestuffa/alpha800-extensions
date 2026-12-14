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
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import com.xcadey.sdk.BikeConfiguration;
import com.xcadey.sdk.ConfigurationListener;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.StatusText;
import alphaext.common.Units;

/** Status, the service items of each bike with their intervals, and a preview of the field. */
public final class ServiceActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private TextView status;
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
        pad = (int) (12 * getResources().getDisplayMetrics().density);
        int slotWidth = getResources().getDisplayMetrics().widthPixels - 2 * pad;
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("Service Tracker");
        title.setTextSize(22);
        column.addView(title);
        TextView help = new TextView(this);
        help.setText("Counts ride hours on each bike and reminds you when a ride starts if something is due. "
                + "Distance comes from the bike's odometer, so only saved rides count. Allow bikes, rider profile, "
                + "ride location, ride metrics, alerts and FIT developer data in Ride extensions. Add Next service "
                + "to a data page to see the most worn item. Tap an item's numbers to change its interval or "
                + "what it has used; press Serviced after a service.");
        column.addView(help);
        status = new TextView(this);
        status.setPadding(0, pad / 2, 0, pad / 2);
        column.addView(status);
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
        column.addView(bikePicker);
        bikeSummary = new TextView(this);
        column.addView(bikeSummary);
        items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        column.addView(items);
        CheckBox startAlert = new CheckBox(this);
        startAlert.setText("Remind me when a ride starts");
        startAlert.setChecked(Store.prefs(this).getBoolean("start-alert", true));
        startAlert.setOnCheckedChangeListener((button, checked) ->
                Store.prefs(this).edit().putBoolean("start-alert", checked).apply());
        column.addView(startAlert);
        column.addView(FieldTheme.chooser(this, () -> {
            shown = null;
            render();
        }));
        TextView label = new TextView(this);
        label.setText("Next service field");
        label.setPadding(0, pad / 2, 0, 0);
        column.addView(label);
        preview = new PreviewSlot(this, slotWidth, 110);
        column.addView(preview.view);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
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

    private void render() {
        if (link == null) return;
        Ledger ledger = Store.get(this);
        long now = System.currentTimeMillis();
        StringBuilder s = new StringBuilder(StatusText.connection(link)).append('\n');
        List<BikeConfiguration> saved = link.bikes();
        s.append("Bikes: ").append(StatusText.access(link, ConfigurationListener.Scope.BIKES))
                .append(saved == null ? "" : ", " + saved.size() + " saved")
                .append("\nRide metrics: ").append(link.metricsGranted() == null ? "waiting"
                        : link.metricsGranted() ? "allowed" : "not allowed");
        if (ledger.current != null) {
            s.append(String.format(Locale.ROOT, "\nCounting this ride: %s", Ledger.amount(
                    ledger.current.seconds / 3600, Ledger.Unit.HOURS, false, true)));
        } else if (ledger.pending != null) {
            s.append("\nLast ride: waiting for it to be saved");
        }
        String last = ServiceExtension.lastAlert;
        if (last != null) s.append("\nLast reminder: ").append(last);
        status.setText(s);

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
        FieldTheme theme = FieldTheme.current(this, null, null);
        preview.setDark(theme.dark);
        if (bike == null) {
            bikeSummary.setText("No bikes yet: allow bike access in Ride extensions.");
            preview.show(ServiceField.views(this, ServiceField.sample(), null, imperial(), preview.width,
                    preview.height, theme));
            return;
        }
        String local = Ledger.LOCAL_ID.equals(bike.id) ? "\nNo saved bike in the XCADEY app, so every ride counts "
                + "when it ends, deleted ones too. Save a bike there to use its odometer." : "";
        bikeSummary.setText(String.format(Locale.ROOT, "%s: %s and %s counted%s",
                bike.name == null || bike.name.isEmpty() ? "Bike" : bike.name,
                Ledger.amount(ledger.counter(bike, Ledger.Unit.HOURS, now), Ledger.Unit.HOURS, false, true),
                bike.odometer == null ? "no distance" : Ledger.amount(Ledger.km(bike), Ledger.Unit.KM, imperial(), true),
                local));
        for (Ledger.Item item : bike.items.values()) items.addView(row(ledger, bike, item, now));
        List<Ledger.Status> list = ledger.statuses(bike, now);
        preview.show(ServiceField.views(this, list.isEmpty() ? null : list.get(0), "No service items", imperial(),
                preview.width, preview.height, theme));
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
            usage.setText(st.usage(imperial()) + " · " + st.left(imperial()));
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
