package alphaext.dynamics;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.FitField;
import com.xcadey.sdk.FitRideWriter;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideState;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeyExtension;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

/**
 * Reads the accelerometer while a ride is recording and turns it into jumps, Grit and Flow. Speed and gradient come
 * from the bike computer's live metrics, or speed from GPS when those aren't allowed.
 */
public final class DynamicsExtension extends XcadeyExtension implements HostLink.Observer, SensorEventListener {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(
            ConfigurationListener.Scope.RIDING_LOCATION, ConfigurationListener.Scope.RIDER_PROFILE);
    static final String TAG = "MtbDynamics";
    static final String PREFS = "dynamics";
    private static final int SAMPLE_MICROS = 10_000; // 100 Hz
    private static final long SAVE_MILLIS = 15_000;
    /** Saved totals older than this belong to an earlier ride. */
    private static final long RESTORE_MILLIS = 30 * 60_000;

    private static final FitField FIT_JUMPS = new FitField(0, FitField.Type.UINT16, "jumps", "count");
    private static final FitField FIT_MAX_AIRTIME = new FitField(1, FitField.Type.FLOAT32, "max_airtime", "s");
    private static final FitField FIT_TOTAL_AIRTIME = new FitField(2, FitField.Type.FLOAT32, "total_airtime", "s");
    private static final FitField FIT_GRIT = new FitField(3, FitField.Type.FLOAT32, "grit", "");
    private static final FitField FIT_FLOW = new FitField(4, FitField.Type.FLOAT32, "flow", "");
    private static final FitField FIT_AIRTIME = new FitField(5, FitField.Type.FLOAT32, "jump_airtime", "s");
    private static final FitField FIT_DISTANCE = new FitField(6, FitField.Type.FLOAT32, "jump_distance", "m");
    private static final FitField FIT_LANDING = new FitField(7, FitField.Type.FLOAT32, "jump_landing", "g");

    /** One ride's numbers, shared with the settings screen in the same process. */
    static final RideDynamics RIDE = new RideDynamics();

    /** Set when riding starts: saved totals are restored or dropped once the ride's time is known. */
    private boolean restorePending;
    /** Accelerometer readings in the last full second, for the status screen. */
    static volatile int samplesPerSecond;
    static volatile String lastAlert = "none yet";
    private static volatile DynamicsExtension running;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile HostLink link;
    private SensorManager sensors;
    private HandlerThread sensorThread;
    private Handler sensorHandler;
    private boolean listening;
    private RideState lastState;
    private long lastMotionMillis = -1;
    private FitRideWriter fit;
    private volatile boolean simulating;
    private long rateSecond = -1;
    private int rateCount;

    private final Runnable periodic = new Runnable() {
        @Override public void run() {
            save();
            writeSession();
            main.postDelayed(this, SAVE_MILLIS);
        }
    };

    @Override
    protected String extensionId() {
        return "mtb-dynamics";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = this;
        sensors = (SensorManager) getSystemService(Context.SENSOR_SERVICE);
        sensorThread = new HandlerThread("dynamics-sensors");
        sensorThread.start();
        sensorHandler = new Handler(sensorThread.getLooper());
        link = HostLink.acquire(this, SCOPES, true, this);
    }

    @Override
    public void onDestroy() {
        running = null;
        stopSensors();
        main.removeCallbacks(periodic);
        if (lastState != null && lastState != RideState.IDLE) save();
        link.release(this);
        sensorThread.quitSafely();
        super.onDestroy();
    }

    private Grants.FitWatch fitWatch;

    /** Learns from each ride whether XCADEY lets this extension write FIT data. */
    private Grants.FitWatch fitWatch() {
        if (fitWatch == null) fitWatch = new Grants.FitWatch(this);
        return fitWatch;
    }

    @Override
    public void onHostChanged(HostLink link) {
        fitWatch().recording(link.riding());
        RideState state = link.rideState();
        if (state != lastState) {
            // HostLink reports IDLE until the bike computer says otherwise, so only an IDLE after riding ends a
            // ride. Starting to ride is either a new ride or this service restarting during one.
            boolean wasRiding = lastState != null && lastState != RideState.IDLE;
            if (state == RideState.IDLE) {
                restorePending = false;
                if (wasRiding) {
                    RIDE.reset();
                    prefs(this).edit().remove("ride").apply();
                }
            } else if (!wasRiding) {
                // A new ride, or this service restarting during one: decide once the ride's time is known.
                RIDE.reset();
                restorePending = true;
            }
            if (state == RideState.RECORDING) startSensors(); else stopSensors();
            main.removeCallbacks(periodic);
            if (state != RideState.IDLE) main.postDelayed(periodic, SAVE_MILLIS);
            lastState = state;
        }
        if (restorePending && rideSeconds(link) != null) {
            restorePending = false;
            restore(link);
        }
        RidingLocation location = link.location();
        if (location != null) {
            FieldTheme.remember(this, location.coordinate().latitude(), location.coordinate().longitude());
        }
        motion(link);
    }

    /** Passes the latest speed and gradient on, once per new sample. */
    private void motion(HostLink link) {
        RideMetrics metrics = link.metrics();
        RidingLocation location = link.location();
        long at;
        double speed = Double.NaN, grade = Double.NaN;
        if (metrics != null && metrics.get(RideMetrics.Metric.SPEED_METERS_PER_SECOND) != null) {
            at = metrics.sampledAtMillis();
            speed = metrics.get(RideMetrics.Metric.SPEED_METERS_PER_SECOND);
            Double g = metrics.get(RideMetrics.Metric.GRADE_PERCENT);
            if (g != null) grade = g;
        } else if (location != null && location.gpsSpeedMetersPerSecond() != null) {
            at = location.timestampMillis();
            speed = location.gpsSpeedMetersPerSecond();
        } else {
            return;
        }
        if (at == lastMotionMillis) return;
        lastMotionMillis = at;
        if (!simulating) RIDE.motion(at, speed, grade);
    }

    private void startSensors() {
        if (listening) return;
        Sensor accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
        if (accelerometer == null) {
            Log.w(TAG, "No accelerometer");
            return;
        }
        listening = sensors.registerListener(this, accelerometer, SAMPLE_MICROS, sensorHandler);
        Log.i(TAG, "Accelerometer " + (listening ? "on" : "refused"));
    }

    private void stopSensors() {
        if (!listening) return;
        sensors.unregisterListener(this);
        listening = false;
        samplesPerSecond = 0;
        Log.i(TAG, "Accelerometer off");
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        long second = event.timestamp / 1_000_000_000L;
        if (second != rateSecond) {
            if (rateSecond >= 0) samplesPerSecond = rateCount;
            rateSecond = second;
            rateCount = 0;
        }
        rateCount++;
        if (simulating) return;
        float x = event.values[0], y = event.values[1], z = event.values[2];
        double g = Math.sqrt(x * x + y * y + z * z) / SensorManager.GRAVITY_EARTH;
        JumpDetector.Jump jump = RIDE.accelerometer(event.timestamp, g);
        if (jump != null) main.post(() -> landed(jump));
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    /** After a jump: an alert, a FIT event and a save. Main thread. */
    private void landed(JumpDetector.Jump jump) {
        Log.i(TAG, String.format(Locale.ROOT, "Jump: %.2f s, %.1f m, %.1f g", jump.airtimeSeconds,
                jump.distanceMeters(), jump.landingG));
        SharedPreferences prefs = prefs(this);
        HostLink current = link;
        if (current != null && current.ready() && prefs.getBoolean("alert", true)) {
            String title = String.format(Locale.ROOT, "Jump · %.2f s", jump.airtimeSeconds);
            String detail = DynamicsField.length(jump.distanceMeters(), current.profile()) + " long · "
                    + DynamicsField.length(jump.heightMeters(), current.profile()) + " high · landed "
                    + String.format(Locale.ROOT, "%.1f g", jump.landingG);
            current.system().showRideAlert("jump", title, detail, 4000,
                    result -> {
                        Grants.result(this, Grant.ALERTS, result);
                        lastAlert = title + ": " + result.status();
                    });
            if (prefs.getBoolean("beep", false)) {
                current.system().playBeepPattern(new int[] {1760, 0, 2349}, new int[] {90, 40, 140}, r -> {});
            }
        }
        FitRideWriter writer = fit;
        if (writer != null) {
            writer.writeEvent(Arrays.asList(FIT_AIRTIME.value(jump.airtimeSeconds),
                    FIT_DISTANCE.value(jump.distanceMeters()), FIT_LANDING.value(jump.landingG)),
                    r -> Log.i(TAG, "FIT jump event: " + r.status()));
        }
        save();
        writeSession();
    }

    private void writeSession() {
        FitRideWriter writer = fit;
        if (writer == null) return;
        DynamicsField.Numbers n = DynamicsField.Numbers.of(RIDE);
        java.util.List<FitField.Value> values = new java.util.ArrayList<>(Arrays.asList(
                FIT_JUMPS.value(n.jumps), FIT_MAX_AIRTIME.value(n.maxAirtime),
                FIT_TOTAL_AIRTIME.value(n.totalAirtime)));
        if (!Double.isNaN(n.rideGrit)) values.add(FIT_GRIT.value(n.rideGrit));
        if (!Double.isNaN(n.rideFlow)) values.add(FIT_FLOW.value(n.rideFlow));
        writer.writeSession(values, r -> {
            if (r.status() != com.xcadey.sdk.OperationResult.Status.OK) Log.w(TAG, "FIT session: " + r.status());
        });
    }

    @Override
    protected Runnable startFit(FitRideWriter writer) {
        fitWatch().started();
        Log.i(TAG, "FIT writer open");
        fit = writer;
        writeSession();
        return () -> {
            writeSession();
            if (fit == writer) fit = null;
        };
    }

    private void save() {
        if (restorePending) return; // would overwrite the totals this ride may still pick up
        Double elapsed = rideSeconds(link);
        prefs(this).edit().putString("ride", RIDE.save()).putLong("savedAt", System.currentTimeMillis())
                .putFloat("rideSeconds", elapsed == null ? -1 : elapsed.floatValue()).apply();
    }

    /** The ride's total time so far, to tell this ride from an earlier one. Null when unknown. */
    private static Double rideSeconds(HostLink link) {
        RideMetrics metrics = link == null ? null : link.metrics();
        return metrics == null ? null : metrics.get(RideMetrics.Metric.TOTAL_ELAPSED_SECONDS);
    }

    /** Picks up saved totals after a restart during a ride. Called once the ride's time is known. */
    private void restore(HostLink link) {
        SharedPreferences prefs = prefs(this);
        long age = System.currentTimeMillis() - prefs.getLong("savedAt", 0);
        float saved = prefs.getFloat("rideSeconds", -1);
        Double now = rideSeconds(link);
        if (now != null && sameRide(age, saved, now) && RIDE.restore(prefs.getString("ride", null))) {
            Log.i(TAG, "Restored this ride's totals");
        } else {
            RIDE.reset();
        }
    }

    /**
     * Saved totals belong to this ride if they were saved recently, at a ride time this ride has already reached.
     * A ride that ended, even one the rider deleted, was saved further into its ride than a new one is.
     */
    static boolean sameRide(long ageMillis, float savedSeconds, double nowSeconds) {
        return ageMillis >= 0 && ageMillis < RESTORE_MILLIS && savedSeconds >= 0 && savedSeconds <= nowSeconds + 5;
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /**
     * Debug builds: plays a recorded-like jump (0.55 s in the air at 6 m/s, landing at 2.4 g) through the detector,
     * so the field, alert and FIT event can be checked without riding. Returns false outside a ride.
     */
    static boolean simulateJump() {
        DynamicsExtension service = running;
        if (service == null || service.lastState == null || service.lastState == RideState.IDLE) return false;
        service.sensorHandler.post(() -> {
            service.simulating = true;
            long t = SystemClock.elapsedRealtimeNanos();
            RIDE.motion(System.currentTimeMillis(), 6, Double.NaN);
            double[][] trace = {{1.0, 0.5}, {0.1, 0.55}, {2.4, 0.08}, {1.2, 0.3}, {1.0, 0.2}};
            JumpDetector.Jump found = null;
            for (double[] part : trace) {
                for (int i = 0; i < Math.round(part[1] * 100); i++) {
                    t += 10_000_000L;
                    JumpDetector.Jump jump = RIDE.accelerometer(t, part[0]);
                    if (jump != null) found = jump;
                }
            }
            service.simulating = false;
            JumpDetector.Jump jump = found;
            if (jump != null) service.main.post(() -> service.landed(jump));
        });
        return true;
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        boolean preview = config.isPreview();
        DynamicsField.Numbers n = preview ? DynamicsField.Numbers.sample() : DynamicsField.Numbers.of(RIDE);
        HostLink current = link;
        switch (fieldId) {
            case "dynamics": {
                RidingLocation location = current == null ? null : current.location();
                FieldTheme theme = location == null ? FieldTheme.current(this, null, null)
                        : FieldTheme.current(this, location.coordinate().latitude(),
                                location.coordinate().longitude());
                return FieldValue.graphic(DynamicsField.views(this, n,
                        current == null ? null : current.profile(), FieldCanvas.width(config),
                        FieldCanvas.height(config), theme));
            }
            case "jumps":
                return FieldValue.number(n.jumps);
            case "last-airtime":
                return number(n.lastAirtime);
            case "max-airtime":
                return n.jumps == 0 ? number(Double.NaN) : FieldValue.number(n.maxAirtime);
            case "jump-distance":
                return number(n.lastDistance);
            case "grit":
                return number(n.grit60);
            case "flow":
                return number(n.rideFlow);
            default:
                return null;
        }
    }

    private static FieldValue number(double value) {
        return Double.isNaN(value) ? null : FieldValue.number(value);
    }
}
