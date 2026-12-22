package alphaext.dynamics;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.TextView;


import java.util.ArrayList;
import java.util.List;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;

/** The jump alert and field colours; opened with {@link Ui#PREVIEWS}, the field for this ride or a sample. */
public final class DynamicsActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private TextView source;
    private PreviewSlot slot;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            render();
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        ui.onChange = this::render;
        previews = Ui.previews(this);
        if (previews) {
            ui.title("Field previews", null);
            source = ui.text("", Ui.MUTED);
            ui.column.addView(source);
            slot = new PreviewSlot(this, ui.width, 200);
            ui.column.addView(slot.view);
            return;
        }
        ui.title("MTB Dynamics", "Jumps, airtime, Grit and Flow from the bike computer's accelerometer.");
        notice = ui.notice();
        ui.section("Alerts");
        CompoundButton alert = ui.toggle("Jump alert", DynamicsExtension.prefs(this), "alert", true);
        CompoundButton beep = ui.toggle("Beep", DynamicsExtension.prefs(this), "beep", false);
        beep.setEnabled(alert.isChecked());
        alert.setOnCheckedChangeListener((b, on) -> {
            DynamicsExtension.prefs(this).edit().putBoolean("alert", on).apply();
            beep.setEnabled(on);
            render();
        });
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Button simulate = ui.button("Simulate a jump (debug build)", () -> {});
            simulate.setOnClickListener(v -> simulate.setText(DynamicsExtension.simulateJump()
                    ? "Simulated a 0.55 s jump" : "Start a ride first"));
        }
        ui.section("Fields");
        ui.add(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, DynamicsExtension.SCOPES, true, this);
        if (previews) main.post(tick);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && getIntent().getBooleanExtra("simulate", false)) {
            getIntent().removeExtra("simulate");
            android.util.Log.i(DynamicsExtension.TAG, "Simulated jump: " + DynamicsExtension.simulateJump());
        }
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(tick);
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) {
        render();
    }

    /** The XCADEY switches MTB Dynamics needs; alerts only with the jump alert on. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.LIVE_METRICS);
        needed.add(Grant.FIT);
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.LOCATION);
        if (DynamicsExtension.prefs(this).getBoolean("alert", true)) needed.add(Grant.ALERTS);
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (!previews) {
            Ui.show(notice, ui.missing(link, needed(), this::render));
            return;
        }
        source.setText(link.riding() ? "This ride" : "Sample ride");
        FieldTheme theme = FieldTheme.current(this, null, null);
        slot.setDark(theme.dark);
        DynamicsField.Numbers n = link.riding() ? DynamicsField.Numbers.of(DynamicsExtension.RIDE)
                : DynamicsField.Numbers.sample();
        slot.show(DynamicsField.views(this, n, link.profile(), slot.width, slot.height, theme));
    }
}
