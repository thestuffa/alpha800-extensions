package alphaext.dynamics;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xcadey.sdk.ConfigurationListener;

import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.StatusText;

/** Status, a sensor check, the alert settings and a preview of the field. */
public final class DynamicsActivity extends Activity implements HostLink.Observer, SensorEventListener {
    private HostLink link;
    private TextView status;
    private TextView sensorLine;
    private PreviewSlot slot;
    private SensorManager sensors;
    private final Handler main = new Handler(Looper.getMainLooper());
    private int count;
    private double sumG, minG = Double.MAX_VALUE, maxG;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            sensorLine.setText(count == 0 ? "Accelerometer: no readings"
                    : String.format(Locale.ROOT, "Accelerometer here: %d readings/s, %.2f g (%.2f–%.2f)", count,
                            sumG / count, minG, maxG));
            count = 0;
            sumG = 0;
            minG = Double.MAX_VALUE;
            maxG = 0;
            render();
            main.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        int pad = (int) (12 * getResources().getDisplayMetrics().density);
        int slotWidth = getResources().getDisplayMetrics().widthPixels - 2 * pad;
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        TextView title = new TextView(this);
        title.setText("MTB Dynamics");
        title.setTextSize(22);
        column.addView(title);
        TextView help = new TextView(this);
        help.setText("Adds MTB Dynamics, Jumps, Last airtime, Max airtime, Last jump distance, Grit and Flow to the "
                + "data page editor's Extension fields. Jumps come from the bike computer's accelerometer while a "
                + "ride is recording.\n\nIn Ride extensions allow ride location, rider profile and live metrics "
                + "(for speed and gradient); allow FIT developer data to save the numbers with the ride.");
        column.addView(help);
        status = new TextView(this);
        status.setPadding(0, pad, 0, pad / 2);
        column.addView(status);
        sensorLine = new TextView(this);
        column.addView(sensorLine);
        CheckBox alert = new CheckBox(this);
        alert.setText("Show an alert after each jump");
        alert.setChecked(DynamicsExtension.prefs(this).getBoolean("alert", true));
        alert.setOnCheckedChangeListener((b, on) -> DynamicsExtension.prefs(this).edit().putBoolean("alert", on)
                .apply());
        column.addView(alert);
        CheckBox beep = new CheckBox(this);
        beep.setText("Beep with it");
        beep.setChecked(DynamicsExtension.prefs(this).getBoolean("beep", false));
        beep.setOnCheckedChangeListener((b, on) -> DynamicsExtension.prefs(this).edit().putBoolean("beep", on)
                .apply());
        column.addView(beep);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Button simulate = new Button(this);
            simulate.setText("Test: simulate a jump (debug build)");
            simulate.setOnClickListener(v -> simulate.setText(DynamicsExtension.simulateJump()
                    ? "Test: simulated a 0.55 s jump" : "Test: start a ride first"));
            column.addView(simulate);
        }
        column.addView(FieldTheme.chooser(this, this::render));
        TextView label = new TextView(this);
        label.setText("\nThis ride");
        column.addView(label);
        slot = new PreviewSlot(this, slotWidth, 200);
        column.addView(slot.view);
        TextView about = new TextView(this);
        about.setText("\nGrit: how rough and steep the riding was, 10 points per g of vibration plus a quarter "
                + "point per percent of gradient above 2%. Flow: braking on descents beyond what coasting slows you, "
                + "times 10; lower is smoother. Airtime is the time the bike reads under 0.5 g between take-off and "
                + "a landing of at least 1.6 g, from 0.2 to 2.5 s, above 9 km/h.");
        column.addView(about);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, DynamicsExtension.SCOPES, true, this);
        Sensor accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer != null) sensors.registerListener(this, accelerometer, 10_000);
        main.post(tick);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0
                && getIntent().getBooleanExtra("simulate", false)) {
            getIntent().removeExtra("simulate");
            android.util.Log.i(DynamicsExtension.TAG, "Simulated jump: " + DynamicsExtension.simulateJump());
        }
    }

    @Override
    protected void onStop() {
        main.removeCallbacks(tick);
        sensors.unregisterListener(this);
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        float x = event.values[0], y = event.values[1], z = event.values[2];
        double g = Math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH;
        count++;
        sumG += g;
        minG = Math.min(minG, g);
        maxG = Math.max(maxG, g);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    @Override
    public void onHostChanged(HostLink link) {
        render();
    }

    private void render() {
        if (link == null) return;
        StringBuilder s = new StringBuilder(StatusText.connection(link)).append('\n');
        s.append("Ride location: ").append(StatusText.access(link, ConfigurationListener.Scope.RIDING_LOCATION))
                .append("\nLive metrics (speed, gradient): ")
                .append(link.metricsGranted() == null ? "unknown" : link.metricsGranted() ? "allowed" : "not allowed")
                .append("\nRide: ").append(link.rideState().name().toLowerCase(Locale.ROOT).replace('_', ' '));
        if (link.riding()) {
            s.append("\nRide extension accelerometer: ").append(DynamicsExtension.samplesPerSecond)
                    .append(" readings/s");
        }
        s.append("\nLast jump alert: ").append(DynamicsExtension.lastAlert);
        status.setText(s);
        FieldTheme theme = FieldTheme.current(this, null, null);
        slot.setDark(theme.dark);
        DynamicsField.Numbers n = link.riding() ? DynamicsField.Numbers.of(DynamicsExtension.RIDE)
                : DynamicsField.Numbers.sample();
        slot.show(DynamicsField.views(this, n, link.profile(), slot.width, slot.height, theme));
    }
}
