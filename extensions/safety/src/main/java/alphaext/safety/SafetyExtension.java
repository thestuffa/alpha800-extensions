package alphaext.safety;

import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.ExtensionRideAlert;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.FitField;
import com.xcadey.sdk.FitRideWriter;
import com.xcadey.sdk.OperationResult;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.RideState;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.XcadeyExtension;
import com.xcadey.sdk.XcadeySystem;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

/**
 * Crash alerts, live tracking and a bike alarm. Messages go to the rider's contact through ntfy, over Wi-Fi or the
 * phone link. Declaring a FIT writer keeps the service bound for the whole ride.
 */
public final class SafetyExtension extends XcadeyExtension
        implements HostLink.Observer, SensorEventListener, SharedPreferences.OnSharedPreferenceChangeListener {
    static final EnumSet<ConfigurationListener.Scope> SCOPES = EnumSet.of(ConfigurationListener.Scope.RIDING_LOCATION);
    private static final String TAG = "RideSafety";
    private static final int SAMPLE_MICROS = 20_000; // 50 Hz
    private static final String ALERT = "safety";
    private static final int NOTE_MS = 6_000;
    private static final long BEEP_EVERY_MS = 5_000;
    private static final long ALARM_BEEPS_MS = 30_000;
    private static final long URGENT_TRACKING_MS = 15 * 60_000;
    private static final double JOINED_LATE_S = 60;
    private static final long START_WAIT_MS = 10_000;
    private static final Map<String, String> JSON = Collections.singletonMap("Content-Type", "application/json");
    private static final FitField FIT_CRASH = new FitField(0, FitField.Type.FLOAT32, "crash_alert_g", "g");
    private static final int[] CRASH_TONES = {2800, 0, 2800, 0, 2800};
    private static final int[] CRASH_TIMES = {250, 150, 250, 150, 250};
    private static final int[] ALARM_TONES = {3200, 2400, 3200, 2400, 3200, 2400};
    private static final int[] ALARM_TIMES = {400, 400, 400, 400, 400, 400};

    /** What the field and the settings screen show. */
    static final class Status {
        final String title;
        final String line;
        /** 0 fine, 1 needs attention, 2 alert. */
        final int level;

        Status(String title, String line, int level) {
            this.title = title;
            this.line = line;
            this.level = level;
        }
    }

    static volatile Status status = new Status("Ride Safety", "Starts with the ride", 0);

    private final CrashDetector crash = new CrashDetector(CrashDetector.Sensitivity.MEDIUM);
    private final MotionAlarm alarm = new MotionAlarm();
    private Outbox outbox;
    private volatile HostLink link;
    private Handler main;
    private HandlerThread sensorThread;
    private Handler sensorHandler;
    private SensorManager sensors;
    private boolean listening;
    private Track track;
    private RideState lastState = RideState.IDLE;
    /** When a ride start waits to be announced (elapsed realtime), or -1. */
    private long startPendingSince = -1;
    private long lastSpeedSample;
    private long lastBeep;
    private long alarmUntil;
    private long urgentUntil;
    private long lastSent;
    private String topic;
    private FitRideWriter fit;
    private Grants.FitWatch fitWatch;
    private boolean ticking;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            if (ticking) main.postDelayed(this, 1_000);
        }
    };

    @Override
    protected String extensionId() {
        return "ride-safety";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        main = new Handler(Looper.getMainLooper());
        sensors = (SensorManager) getSystemService(SENSOR_SERVICE);
        sensorThread = new HandlerThread("safety-sensors");
        sensorThread.start();
        sensorHandler = new Handler(sensorThread.getLooper());
        topic = Settings.topic(this);
        outbox = SendJob.outbox(this);
        crash.setSensitivity(Settings.sensitivity(this));
        Settings.prefs(this).registerOnSharedPreferenceChangeListener(this);
        link = HostLink.acquire(this, SCOPES, true, this);
    }

    @Override
    public void onDestroy() {
        // XCADEY stops running the extension when the ride ends, sometimes before saying so: a ride last seen
        // paused by hand has ended.
        stopping = true;
        if (lastState == RideState.PAUSED_MANUALLY) finished(SystemClock.elapsedRealtime());
        outbox.abandon();
        SendJob.schedule(this);
        ticking = false;
        main.removeCallbacks(ticker);
        stopSensors();
        sensorThread.quitSafely();
        Settings.prefs(this).unregisterOnSharedPreferenceChangeListener(this);
        link.release(this);
        super.onDestroy();
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        topic = Settings.topic(this);
        crash.setSensitivity(Settings.sensitivity(this));
    }

    private Grants.FitWatch fitWatch() {
        if (fitWatch == null) fitWatch = new Grants.FitWatch(this);
        return fitWatch;
    }

    @Override
    protected Runnable startFit(FitRideWriter writer) {
        fitWatch().started();
        fit = writer;
        return () -> {
            if (fit == writer) fit = null;
        };
    }

    @Override
    public void onHostChanged(HostLink link) {
        if (!link.ready() || !link.rideStateKnown()) return;
        fitWatch().recording(link.riding());
        RideState state = link.rideState();
        if (state != lastState) {
            changedState(lastState, state);
            lastState = state;
        }
        if (state == RideState.IDLE) return;
        long now = SystemClock.elapsedRealtime();
        Double elapsed = elapsedSeconds(link);
        if (track != null && elapsed != null) track.startedBy(System.currentTimeMillis() / 1000 - Math.round(elapsed));
        announceStart(elapsed, now);
        RidingLocation location = link.location();
        if (location != null && track != null) {
            track.add(now, System.currentTimeMillis() / 1000, location.coordinate().latitude(),
                    location.coordinate().longitude());
        }
        speed(link, location, now);
    }

    private void speed(HostLink link, RidingLocation location, long now) {
        RideMetrics metrics = link.metrics();
        Double speed = null;
        long at = 0;
        if (metrics != null && metrics.get(RideMetrics.Metric.SPEED_METERS_PER_SECOND) != null) {
            speed = metrics.get(RideMetrics.Metric.SPEED_METERS_PER_SECOND);
            at = metrics.sampledAtMillis();
        } else if (location != null && location.gpsSpeedMetersPerSecond() != null) {
            speed = location.gpsSpeedMetersPerSecond();
            at = location.timestampMillis();
        }
        if (speed == null || at == lastSpeedSample) return;
        lastSpeedSample = at;
        handle(crash.speed(now, speed));
    }

    /**
     * Sends "Ride started" once the ride's time is known, or after {@link #START_WAIT_MS} without it. A restarted
     * extension (Android stopped it, or an update) joins a ride the contact already knows of, and says nothing.
     */
    private void announceStart(Double elapsed, long now) {
        if (startPendingSince < 0 || elapsed == null && now - startPendingSince < START_WAIT_MS) return;
        startPendingSince = -1;
        if (joinedLate(elapsed)) return;
        send(new Ntfy.Message(topic, "Ride started", "Follow live: " + Settings.link(topic), Ntfy.LOW,
                "bike", Settings.link(topic)));
    }

    private static Double elapsedSeconds(HostLink link) {
        RideMetrics metrics = link == null ? null : link.metrics();
        return metrics == null ? null : metrics.get(RideMetrics.Metric.TOTAL_ELAPSED_SECONDS);
    }

    /** True when the ride was already this old as the extension saw it start: it isn't a new ride. */
    static boolean joinedLate(Double elapsedSeconds) {
        return elapsedSeconds != null && elapsedSeconds > JOINED_LATE_S;
    }

    private void changedState(RideState from, RideState to) {
        long now = SystemClock.elapsedRealtime();
        Log.i(TAG, "Ride " + from + " -> " + to);
        if (from == RideState.IDLE) {
            track = new Track(now, System.currentTimeMillis() / 1000);
            startSensors();
            startTicking();
            if (Settings.track(this)) startPendingSince = now;
        }
        if (to == RideState.PAUSED_MANUALLY) handle(crash.cancel());
        if (from == RideState.PAUSED_MANUALLY && to == RideState.RECORDING && alarm.armed()) {
            alarm.disarm();
            note("Bike alarm off", null);
        }
        if (to == RideState.IDLE) {
            startPendingSince = -1;
            handle(crash.cancel());
            alarm.disarm();
            finished(now);
            stopSensors();
        }
        refresh();
    }

    /** The rest of the track and "Ride finished", once. */
    private void finished(long now) {
        Track ended = track;
        track = null;
        if (ended == null || !Settings.track(this)) return;
        List<Track.Point> rest = ended.due(Long.MAX_VALUE / 2, true);
        if (rest != null) send(Ntfy.positions(topic, ended.rideStart(), rest));
        Track.Point last = ended.latest();
        send(new Ntfy.Message(topic, "Ride finished",
                last == null ? "Ride finished." : "Finished here: " + Ntfy.mapLink(last.lat, last.lon),
                Ntfy.LOW, "checkered_flag", last == null ? null : Ntfy.mapLink(last.lat, last.lon)));
    }

    private void startTicking() {
        if (ticking) return;
        ticking = true;
        main.post(ticker);
    }

    /** Once a second while riding, and until the last message is out. */
    private void tick() {
        long now = SystemClock.elapsedRealtime();
        handle(crash.tick(now));
        if (crash.state() == CrashDetector.State.COUNTDOWN) {
            showCountdown(now);
        }
        if (now < alarmUntil && now - lastBeep >= BEEP_EVERY_MS) {
            lastBeep = now;
            beep(ALARM_TONES, ALARM_TIMES);
        }
        if (lastState != RideState.IDLE) announceStart(elapsedSeconds(link), now);
        if (track != null && Settings.track(this) || urgent(now)) flushTrack(now, false);
        ask();
        refresh();
        if (lastState == RideState.IDLE && outbox.size() == 0) ticking = false;
    }

    private boolean urgent(long now) {
        return now < urgentUntil || crash.state() == CrashDetector.State.SENT;
    }

    private void flushTrack(long now, boolean all) {
        if (track == null) return;
        List<Track.Point> batch = track.due(all ? Long.MAX_VALUE / 2 : now, urgent(now));
        if (batch == null) return;
        track.sent(now, batch);
        Double elapsed = elapsedSeconds(link);
        if (elapsed != null) track.startedBy(System.currentTimeMillis() / 1000 - Math.round(elapsed));
        send(Ntfy.positions(topic, track.rideStart(), batch));
    }

    private void handle(CrashDetector.Event event) {
        if (event == null) return;
        long now = SystemClock.elapsedRealtime();
        Log.i(TAG, "Crash detector: " + event);
        switch (event) {
            case COUNTDOWN:
                if (!Settings.crash(this)) {
                    crash.cancel();
                    return;
                }
                lastBeep = 0;
                showCountdown(now);
                break;
            case SEND:
                urgentUntil = now + URGENT_TRACKING_MS;
                send(crashMessage());
                writeFitEvent();
                persistent("Alerting your contact", "Press I'm OK if you're fine");
                beep(CRASH_TONES, CRASH_TIMES);
                break;
            case CANCELLED:
                clearAlert();
                note("Crash alert cancelled", null);
                break;
            case CANCELLED_AFTER_SENDING:
                urgentUntil = 0;
                send(new Ntfy.Message(topic, "I'm OK", "False alarm: the rider is fine.", Ntfy.HIGH,
                        "white_check_mark", Settings.link(topic)));
                clearAlert();
                note("I'm OK", "Telling your contact");
                break;
            default:
                break;
        }
        refresh();
    }

    private Ntfy.Message crashMessage() {
        String time = new SimpleDateFormat("HH:mm", Locale.ROOT).format(new Date());
        StringBuilder body = new StringBuilder();
        if (crash.tipped()) {
            body.append("The bike fell on its side at ").append(time).append(" and hasn't moved since.");
        } else {
            body.append(String.format(Locale.ROOT, "Hard impact (%.1f g) at %s, then no movement and no answer.",
                    crash.impactG(), time));
        }
        Track.Point last = track == null ? null : track.latest();
        if (last != null) body.append("\nPosition: ").append(Ntfy.mapLink(last.lat, last.lon));
        body.append("\nLive map: ").append(Settings.link(topic));
        int battery = battery();
        if (battery >= 0) body.append("\nBike computer battery: ").append(battery).append('%');
        return new Ntfy.Message(topic, "Possible crash", body.toString(), Ntfy.URGENT, "rotating_light",
                Settings.link(topic));
    }

    private int battery() {
        Intent intent = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (intent == null) return -1;
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        return level < 0 || scale <= 0 ? -1 : Math.round(100f * level / scale);
    }

    /** A marker in the ride file where the alert went out, with the impact in g (0 for a tip-over). */
    private void writeFitEvent() {
        FitRideWriter writer = fit;
        if (writer == null) return;
        writer.writeEvent(Collections.singletonList(FIT_CRASH.value(crash.impactG())),
                result -> Grants.result(this, Grant.FIT, result));
    }

    private void showCountdown(long now) {
        long left = (crash.countdownLeft(now) + 999) / 1000;
        persistent("Crash? Alert in " + left + " s", "Ride on or press I'm OK if you're fine");
        if (now - lastBeep >= BEEP_EVERY_MS) {
            lastBeep = now;
            beep(CRASH_TONES, CRASH_TIMES);
        }
    }

    @Override
    protected void onBonusAction(String actionId) {
        long now = SystemClock.elapsedRealtime();
        if ("im-ok".equals(actionId)) {
            CrashDetector.Event event = crash.cancel();
            if (event == null) {
                if (now < alarmUntil) {
                    alarmUntil = 0;
                    clearAlert();
                }
                note("No crash alert on", null);
            }
            handle(event);
        } else if ("bike-alarm".equals(actionId)) {
            if (alarm.armed()) {
                alarm.disarm();
                alarmUntil = 0;
                clearAlert();
                note("Bike alarm off", null);
            } else {
                startSensors();
                alarm.arm(now);
                note("Bike alarm on", "Moving the bike sounds it and tells your contact");
            }
            refresh();
        }
    }

    private void alarmTriggered() {
        long now = SystemClock.elapsedRealtime();
        if (!alarm.armed()) return;
        alarmUntil = now + ALARM_BEEPS_MS;
        urgentUntil = now + URGENT_TRACKING_MS;
        lastBeep = 0;
        persistent("Bike moved", "Alerting your contact");
        Track.Point last = track == null ? null : track.latest();
        String body = "Someone moved the bike."
                + (last == null ? "" : "\nPosition: " + Ntfy.mapLink(last.lat, last.lon))
                + "\nLive map: " + Settings.link(topic);
        send(new Ntfy.Message(topic, "Bike moved", body, Ntfy.URGENT, "rotating_light", Settings.link(topic)));
        refresh();
    }

    // Requests to the host. It runs one at a time for each extension and answers BUSY to the rest, so they all go
    // through here, on the main thread: the alert first, then a beep, then a message.

    /** A request to the host; calls {@code done} with its answer. */
    private interface Request {
        void run(XcadeySystem system, java.util.function.Consumer<OperationResult> done);
    }

    private boolean asking;
    /** Being destroyed: what's left goes to {@link SendJob}. */
    private boolean stopping;
    private Request alertRequest;
    private String alertWhat;
    private Request beepRequest;

    private void send(Ntfy.Message message) {
        outbox.add(System.currentTimeMillis(), message);
        startTicking();
        ask();
    }

    /** Starts the most important waiting request, if the host isn't answering another. */
    private void ask() {
        HostLink current = link;
        if (stopping || asking || current == null || !current.ready()) return;
        if (alertRequest != null) {
            Request request = alertRequest;
            String what = alertWhat;
            alertRequest = null;
            run(current, request, result -> {
                Grants.result(this, Grant.ALERTS, result);
                if (result.status() == OperationResult.Status.BUSY && alertRequest == null) {
                    alertRequest = request; // nothing newer: try again
                    alertWhat = what;
                } else if (result.status() != OperationResult.Status.OK) {
                    Log.w(TAG, what + ": " + result.status());
                }
            });
            return;
        }
        if (beepRequest != null) {
            Request request = beepRequest;
            beepRequest = null;
            run(current, request, result -> {
                Grants.result(this, Grant.ALERTS, result);
                if (result.status() != OperationResult.Status.OK) Log.w(TAG, "Beep: " + result.status());
                // XCADEY answers this way while its Sound setting is off.
                if (result.status() == OperationResult.Status.OK) Settings.setSoundOff(this, false);
                else if (result.status() == OperationResult.Status.INVALID_STATE) Settings.setSoundOff(this, true);
            });
            return;
        }
        Ntfy.Message message = outbox.next(System.currentTimeMillis());
        if (message == null) return;
        // Not waiting for a connection: offline it fails at once and the alerts aren't held up; the outbox retries.
        run(current, (system, done) -> system.makeHttpRequest("POST", Ntfy.SERVER, JSON, message.json(), false,
                done::accept), result -> {
                    Grants.result(this, Grant.NETWORK, result);
                    long at = System.currentTimeMillis();
                    int code = result.status() == OperationResult.Status.OK ? result.httpStatusCode() : 0;
                    if (code >= 200 && code < 300) {
                        outbox.sent();
                        lastSent = System.currentTimeMillis();
                        Log.i(TAG, "Sent " + (message.title == null ? "positions" : "\"" + message.title + "\"") + " via "
                                + result.httpTransport());
                    } else {
                        outbox.failed(at);
                        Log.w(TAG, "Not sent: " + result.status() + " " + code);
                    }
                    refresh();
                });
    }

    private void run(HostLink current, Request request, java.util.function.Consumer<OperationResult> then) {
        asking = true;
        request.run(current.system(), result -> {
            asking = false;
            then.accept(result);
            ask();
        });
    }

    /** The alert to show; replaces one not shown yet. */
    private void alert(String what, Request request) {
        alertRequest = request;
        alertWhat = what;
        ask();
    }

    private void persistent(String title, String detail) {
        alert("Alert " + title, (system, done) -> system.showRideAlert(ExtensionRideAlert.untilDismissed(ALERT, title,
                detail, null, 0xFFFFFFFF, 0xFFC62828), done::accept));
    }

    private void note(String title, String detail) {
        alert("Note " + title, (system, done) -> system.showRideAlert(ALERT, title, detail == null ? "" : detail,
                NOTE_MS, done::accept));
    }

    private void clearAlert() {
        alert("Clear", (system, done) -> system.clearRideAlert(ALERT, done::accept));
    }

    private void beep(int[] tones, int[] times) {
        beepRequest = (system, done) -> system.playBeepPattern(tones, times, done::accept);
        ask();
    }

    // Accelerometer.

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
        if (!listening || alarm.armed()) return;
        sensors.unregisterListener(this);
        listening = false;
    }

    @Override
    public void onSensorChanged(SensorEvent event) {
        long now = SystemClock.elapsedRealtime();
        float x = event.values[0], y = event.values[1], z = event.values[2];
        CrashDetector.Event crashEvent = crash.accel(now, x, y, z);
        if (crashEvent != null) main.post(() -> handle(crashEvent));
        if (alarm.accel(now, x, y, z)) main.post(this::alarmTriggered);
    }

    @Override
    public void onAccuracyChanged(Sensor sensor, int accuracy) {}

    // Field.

    private void refresh() {
        status = status(SystemClock.elapsedRealtime());
    }

    private Status status(long now) {
        HostLink current = link;
        if (current == null || !current.ready()) return new Status("Ride Safety", "Starts with the ride", 0);
        switch (crash.state()) {
            case COUNTDOWN:
                return new Status("Alert in " + (crash.countdownLeft(now) + 999) / 1000 + " s",
                        "Ride on or press I'm OK", 2);
            case SENT:
                return new Status(outbox.failures() > 0 ? "Sending alert…" : "Alert sent", "Press I'm OK if fine",
                        2);
            default:
                break;
        }
        if (now < alarmUntil) return new Status("Bike moved", "Alerting your contact", 2);
        if (alarm.armed()) return new Status("Bike alarm on", "Press again to turn off", 1);
        if (current.access(ConfigurationListener.Scope.RIDING_LOCATION) == ConfigurationListener.Access.DENIED) {
            return new Status("No location", "Allow ride location", 1);
        }
        if (outbox.failures() >= 3) return new Status("Not connected", outbox.size() + " waiting to send", 1);
        if (lastState == RideState.IDLE) return new Status("Ride Safety", "Starts with the ride", 0);
        String title = Settings.track(this) ? "Live tracking" : Settings.crash(this) ? "Crash alerts on" : "Off";
        String line = lastSent == 0 ? (Settings.crash(this) ? "Crash alerts on" : "") : "Sent "
                + ago(System.currentTimeMillis() - lastSent);
        return new Status(title, line, 0);
    }

    static String ago(long ms) {
        long minutes = ms / 60_000;
        return minutes < 1 ? "just now" : minutes + " min ago";
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        if (!"safety".equals(fieldId)) return null;
        int width = FieldCanvas.width(config), height = FieldCanvas.height(config);
        FieldTheme theme = FieldTheme.current(this, link);
        Status shown = config.isPreview() ? new Status("Live tracking", "Sent 2 min ago", 0) : status;
        return FieldValue.graphic(SafetyField.views(this, shown, width, height, theme));
    }
}
