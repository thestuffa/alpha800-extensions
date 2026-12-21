package alphaext.service;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Switch;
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
    private LinearLayout bikeText;
    private ImageView bikeChevron;
    private final List<String> bikeNames = new ArrayList<>();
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
        LinearLayout bikeRow = Ui.row(this);
        bikeText = Ui.rowText(this, "Bike", null);
        bikeRow.addView(bikeText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        bikeChevron = new ImageView(this);
        bikeChevron.setImageDrawable(Ui.chevron(this, true, Ui.MUTED));
        bikeRow.addView(bikeChevron, new LinearLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24)));
        bikeRow.setOnClickListener(v -> pickBike());
        ui.add(bikeRow);
        items = new LinearLayout(this);
        items.setOrientation(LinearLayout.VERTICAL);
        ui.add(items);
        ui.section("Alerts");
        ui.toggle("Ride start reminder", Store.prefs(this), "start-alert", true);
        ui.section("Fields");
        ui.add(FieldTheme.chooser(this, () -> {}));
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
            bikeNames.clear();
            for (Ledger.Bike bike : ledger.bikes.values()) {
                String name = bike.name == null || bike.name.isEmpty() ? "Bike" : bike.name;
                bikeNames.add(bike.active ? name + " (active)" : name);
            }
            Ledger.Bike active = ledger.active();
            if (shownBikeId == null && active != null) shownBikeId = active.id;
        }
        Ledger.Bike bike = shownBikeId == null ? null : ledger.bikes.get(shownBikeId);
        if (bike == null && !bikeIds.isEmpty()) bike = ledger.bikes.get(bikeIds.get(0));
        bikeChevron.setVisibility(bikeIds.size() > 1 ? View.VISIBLE : View.GONE);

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
            ((TextView) bikeText.getChildAt(0)).setText("No bikes yet");
            Ui.setLine(bikeText, null);
            return;
        }
        String total = Ledger.amount(ledger.counter(bike, Ledger.Unit.HOURS, now), Ledger.Unit.HOURS, false, true);
        if (bike.odometer != null) total += " · " + Ledger.amount(Ledger.km(bike), Ledger.Unit.KM, imperial(), true);
        ((TextView) bikeText.getChildAt(0)).setText(bike.name == null || bike.name.isEmpty() ? "Bike" : bike.name);
        Ui.setLine(bikeText, total);
        for (Ledger.Item item : bike.items.values()) Ui.addRow(items, row(ledger, bike, item, now));
    }

    private void pickBike() {
        if (bikeIds.size() < 2) return;
        int at = Math.max(0, bikeIds.indexOf(shownBikeId));
        new AlertDialog.Builder(this)
                .setTitle("Bike")
                .setSingleChoiceItems(bikeNames.toArray(new String[0]), at, (d, which) -> {
                    d.dismiss();
                    shownBikeId = bikeIds.get(which);
                    shown = null;
                    render();
                })
                .show();
    }

    /**
     * A part: its name and a switch; when on, what's been used of its interval with a bar, and a "Serviced" pill.
     * Tapping the row edits the interval and the use so far.
     */
    private View row(Ledger ledger, Ledger.Bike bike, Ledger.Item item, long now) {
        LinearLayout row = Ui.row(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(Gravity.NO_GRAVITY);
        row.setOnClickListener(v -> edit(ledger, bike, item));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Ledger.Status st = ledger.status(bike, item, now);
        String line = item.on ? null : "every " + Ledger.amount(item.interval, item.kind.unit, imperial(), true);
        top.addView(Ui.rowText(this, item.kind.name, line),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Switch on = Ui.switchView(this);
        on.setChecked(item.on);
        on.setContentDescription(item.kind.name);
        on.setOnCheckedChangeListener((button, checked) -> {
            item.on = checked;
            changed();
        });
        top.addView(on);
        row.addView(top);
        if (!item.on) return row;

        // What's been used, with a small "Serviced" text button on the same line, and a bar under both.
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setPadding(0, 0, 0, Ui.dp(this, 4));
        LinearLayout usageLine = new LinearLayout(this);
        usageLine.setGravity(Gravity.CENTER_VERTICAL);
        int color = st.due() ? Ui.ERROR : st.soon() ? 0xFFB25E02 : Ui.PRIMARY;
        TextView used = new TextView(this);
        used.setText(st.due() ? "Due · " + st.usage(imperial()) : st.usage(imperial()));
        used.setTextSize(14);
        used.setTextColor(st.due() || st.soon() ? color : Ui.MUTED);
        usageLine.addView(used, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        usageLine.addView(servicedButton(ledger, bike, item));
        bottom.addView(usageLine);
        bottom.addView(bar(st.fraction(), color), new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this, 6)));
        row.addView(bottom);
        return row;
    }

    /** A small text button: marks the item serviced after asking. */
    private Button servicedButton(Ledger ledger, Ledger.Bike bike, Ledger.Item item) {
        Button done = new Button(this);
        done.setText("Serviced");
        done.setAllCaps(false);
        done.setTextSize(14);
        done.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        done.setTextColor(Ui.PRIMARY);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(Ui.dp(this, 18));
        done.setBackground(new RippleDrawable(ColorStateList.valueOf(0x1F68548E), null, mask));
        done.setStateListAnimator(null);
        done.setMinWidth(0);
        done.setMinimumWidth(0);
        done.setMinHeight(Ui.dp(this, 36));
        done.setMinimumHeight(Ui.dp(this, 36));
        done.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 10), 0);
        done.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle(item.kind.name)
                .setMessage("Mark it serviced now? Its counter goes back to 0.")
                .setPositiveButton("Serviced", (d, w) -> {
                    ledger.setUsed(bike, item, 0, System.currentTimeMillis());
                    changed();
                })
                .setNegativeButton("Cancel", null)
                .show());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 36));
        lp.rightMargin = -Ui.dp(this, 10);
        done.setLayoutParams(lp);
        return done;
    }

    /** A rounded bar, filled to fraction (0–1). */
    private View bar(double fraction, int color) {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgress((int) Math.round(Math.max(0, Math.min(1, fraction)) * 1000));
        GradientDrawable track = new GradientDrawable();
        track.setColor(Ui.TONAL);
        track.setCornerRadius(Ui.dp(this, 3));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(Ui.dp(this, 3));
        LayerDrawable drawable = new LayerDrawable(new Drawable[] {track,
                new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL)});
        drawable.setId(0, android.R.id.background);
        drawable.setId(1, android.R.id.progress);
        bar.setProgressDrawable(drawable);
        return bar;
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
