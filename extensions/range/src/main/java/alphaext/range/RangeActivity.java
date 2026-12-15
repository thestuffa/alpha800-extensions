package alphaext.range;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import alphaext.common.FieldTheme;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;

/** The alert and reserve; with {@link Ui#PREVIEWS}, the three fields, live during a ride or with samples. */
public final class RangeActivity extends Activity implements HostLink.Observer {
    private static final String[] FIELDS = {"battery-at-finish", "battery-range", "battery-use"};

    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private final List<PreviewSlot> slots = new ArrayList<>();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        ui.onChange = this::render;
        previews = Ui.previews(this);
        if (previews) {
            ui.title("Field previews", null);
            for (int i = 0; i < FIELDS.length; i++) {
                PreviewSlot slot = new PreviewSlot(this, i == 0 ? ui.width : ui.width / 2 + 40, i == 0 ? 130 : 110);
                slots.add(slot);
                ui.column.addView(slot.view);
            }
            return;
        }
        ui.title("E-bike Range", "Battery at the end of your course and the range left, learned from how you ride.");
        notice = ui.notice();
        ui.section("Alerts");
        ui.toggle("Low battery at finish", Store.prefs(this), "alert", true);
        ui.column.addView(reserveRow());
        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
    }

    private LinearLayout reserveRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView label = new TextView(this);
        label.setText("Reserve at finish");
        label.setTextSize(16);
        label.setTextColor(0xFF212121);
        row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        String[] names = new String[Store.RESERVES.length];
        int selected = 0;
        for (int i = 0; i < names.length; i++) {
            names[i] = Store.RESERVES[i] + "%";
            if (Store.RESERVES[i] == Store.reserve(this)) selected = i;
        }
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Store.setReserve(RangeActivity.this, Store.RESERVES[position]);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        row.addView(spinner);
        return row;
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, RangeExtension.SCOPES, true, this);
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

    /** The XCADEY switches E-bike Range needs; alerts only with the alert on. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.LIVE_METRICS);
        needed.add(Grant.FIT);
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.BIKES);
        needed.add(Grant.NAVIGATION);
        if (Store.alert(this)) needed.add(Grant.ALERTS);
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (!previews) {
            Ui.show(notice, ui.missing(link, needed(), this::render));
            return;
        }
        FieldTheme theme = FieldTheme.current(this, null, null);
        Energy energy = RangeExtension.energy;
        boolean live = energy != null && energy.started();
        for (int i = 0; i < FIELDS.length; i++) {
            PreviewSlot slot = slots.get(i);
            RangeField.Card card = live ? RangeExtension.card(FIELDS[i], link, energy, RangeExtension.capacityWh,
                    Store.reserve(this)) : RangeField.sample(FIELDS[i]);
            slot.setDark(theme.dark);
            slot.show(RangeField.views(this, card, slot.width, slot.height, theme));
        }
    }
}
