package alphaext.headwind;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.TypedValue;
import android.widget.RemoteViews;

import com.xcadey.sdk.ConfigurationListener;
import com.xcadey.sdk.FieldValue;
import com.xcadey.sdk.FitField;
import com.xcadey.sdk.FitRideWriter;
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.GraphicFieldConfig;
import com.xcadey.sdk.NumericFieldConfig;
import com.xcadey.sdk.RideState;
import com.xcadey.sdk.RiderProfile;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.XcadeyExtension;

import java.util.EnumSet;
import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.Units;

public final class HeadwindExtension extends XcadeyExtension implements HostLink.Observer {
    static final EnumSet<ConfigurationListener.Scope> SCOPES =
            EnumSet.of(ConfigurationListener.Scope.RIDING_LOCATION, ConfigurationListener.Scope.RIDER_PROFILE);
    private static final long OLD_MINUTES = 60;
    static final String PREFS = "headwind";
    private static final int RAIN_ALERT_MS = 6_000;
    /** The last rain alert and the host's answer, for the settings screen. */
    static volatile String lastRainAlert = "none yet";

    // Weather in the ride file. Recording also keeps the extension running for the whole ride, which the rain alert
    // needs: otherwise the bike computer runs it only while one of its fields is on screen.
    private static final FitField FIT_WIND = new FitField(0, FitField.Type.FLOAT32, "wind_speed", "m/s");
    private static final FitField FIT_HEADWIND = new FitField(1, FitField.Type.FLOAT32, "headwind", "m/s");
    private static final FitField FIT_TEMPERATURE = new FitField(2, FitField.Type.FLOAT32, "air_temperature", "C");
    private static final FitField FIT_RAIN = new FitField(3, FitField.Type.FLOAT32, "rain", "mm/h");
    private static final FitField FIT_RAIN_IN = new FitField(4, FitField.Type.UINT16, "rain_in", "min");

    private FitRideWriter fit;
    private volatile HostLink link;
    private final Rain.Alerter rainAlerter = new Rain.Alerter();
    private RideState lastRideState;

    @Override
    protected String extensionId() {
        return "headwind";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Weather.restore(this);
        link = HostLink.acquire(this, SCOPES, false, this);
        Weather.onUpdate = this::checkRain;
    }

    @Override
    public void onDestroy() {
        Weather.onUpdate = null;
        link.release(this);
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
        Heading.update(link.location());
        if (link.location() != null) {
            FieldTheme.remember(this, link.location().coordinate().latitude(),
                    link.location().coordinate().longitude());
        }
        Weather.refreshIfNeeded(this, link, false);
        RideState state = link.rideState();
        if (state != lastRideState && state == RideState.IDLE) rainAlerter.reset();
        lastRideState = state;
        checkRain();
        writeRecord();
    }

    @Override
    protected Runnable startFit(FitRideWriter writer) {
        fitWatch().started();
        fit = writer;
        writeRecord();
        return () -> {
            if (fit == writer) fit = null;
        };
    }

    /** The current weather as the latest sample's developer values. */
    private void writeRecord() {
        FitRideWriter writer = fit;
        Weather.Snapshot weather = Weather.current();
        if (writer == null || weather == null || weather.ageMinutes() >= OLD_MINUTES) return;
        java.util.List<FitField.Value> values = new java.util.ArrayList<>();
        values.add(FIT_WIND.value(weather.windMetersPerSecond));
        values.add(FIT_TEMPERATURE.value(weather.temperatureCelsius));
        Double heading = Heading.degrees();
        if (heading != null) values.add(FIT_HEADWIND.value(headwind(weather, heading)));
        Rain rain = Weather.rain();
        int slot = rain == null ? -1 : rain.slot(System.currentTimeMillis() / 1000);
        if (slot >= 0) values.add(FIT_RAIN.value(rain.rate(slot)));
        writer.writeRecord(values, result -> {});
    }

    /** Warns once when rain is due within half an hour or has started (setting "rain-alert"). */
    private void checkRain() {
        HostLink link = this.link;
        Rain rain = Weather.rain();
        if (link == null || rain == null || !link.ready() || !link.riding()) return;
        Rain.Outlook due = rainAlerter.update(rain.outlook(System.currentTimeMillis()));
        if (due == null || !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("rain-alert", true)) return;
        String title = due.alertTitle();
        FitRideWriter writer = fit;
        if (writer != null) {
            writer.writeEvent(java.util.Collections.singletonList(
                    FIT_RAIN_IN.value(due.kind == Rain.Kind.RAINING ? 0 : due.minutes)), result -> {});
        }
        link.system().showRideAlert("rain", title, due.alertDetail(), RAIN_ALERT_MS,
                result -> {
                    Grants.result(this, Grant.ALERTS, result);
                    lastRainAlert = title + ": " + result.status();
                });
    }

    /** The weather the field pickers and the previews screen show without a forecast. */
    static Weather.Snapshot previewWeather() {
        return new Weather.Snapshot(4.5, 30, 8.1, 18, 0, 0, System.currentTimeMillis());
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        boolean preview = config.isPreview();
        Weather.Snapshot weather = preview ? previewWeather() : Weather.current();
        Double heading = preview ? Double.valueOf(0) : Heading.degrees();
        RiderProfile profile = link == null ? null : link.profile();
        switch (fieldId) {
            case "wind-arrow":
                return FieldValue.graphic(arrowViews(this, weather, heading, profile, FieldCanvas.width(config),
                        FieldCanvas.height(config), theme(link)));
            case "headwind-speed":
                if (weather == null) return status(config, "No weather");
                if (heading == null) return status(config, "No heading");
                return speed(config, headwind(weather, heading));
            case "wind-speed":
                return weather == null ? status(config, "No weather") : speed(config, weather.windMetersPerSecond);
            case "wind-gust":
                return weather == null ? status(config, "No weather") : speed(config, weather.gustMetersPerSecond);
            case "rain-forecast": {
                Rain rain = preview ? previewRain(System.currentTimeMillis()) : Weather.rain();
                return FieldValue.graphic(rainViews(this, rain, System.currentTimeMillis(),
                        weather == null ? 0 : weather.fetchedAtMillis, FieldCanvas.width(config),
                        FieldCanvas.height(config), theme(link)));
            }
            case "rain-in": {
                Rain rain = preview ? previewRain(System.currentTimeMillis()) : Weather.rain();
                Rain.Outlook outlook = rain == null ? null : rain.outlook(System.currentTimeMillis());
                if (outlook == null || outlook.kind == Rain.Kind.NONE) return status(config, "No forecast");
                if (outlook.kind == Rain.Kind.DRY) return status(config, outlook.headline());
                return FieldValue.number(outlook.kind == Rain.Kind.RAINING ? 0 : outlook.minutes);
            }
            case "air-temperature":
                if (weather == null) return status(config, "No weather");
                if (config.supportsNumericDisplayUpdates()
                        && config.supportsFormat(GraphicFieldConfig.Format.TEMPERATURE)) {
                    return FieldValue.number(weather.temperatureCelsius,
                            new NumericFieldConfig(GraphicFieldConfig.Format.TEMPERATURE, "", null));
                }
                return FieldValue.number(weather.temperatureCelsius);
            default:
                return null;
        }
    }

    private FieldTheme theme(HostLink link) {
        RidingLocation location = link == null ? null : link.location();
        if (location == null) return FieldTheme.current(this, null, null);
        return FieldTheme.current(this, location.coordinate().latitude(), location.coordinate().longitude());
    }

    /** Wind component against the rider in m/s; negative is a tailwind. */
    static double headwind(Weather.Snapshot weather, double heading) {
        return weather.windMetersPerSecond * Math.cos(Math.toRadians(weather.windFromDegrees - heading));
    }

    private static FieldValue speed(FieldViewConfig config, double metersPerSecond) {
        if (!config.supportsNumericDisplayUpdates()) return FieldValue.number(metersPerSecond);
        return FieldValue.number(metersPerSecond, new NumericFieldConfig(GraphicFieldConfig.Format.SPEED, "", null));
    }

    private static FieldValue status(FieldViewConfig config, String message) {
        if (!config.supportsNumericDisplayUpdates()) return null;
        return FieldValue.number(null, new NumericFieldConfig(null, message, null));
    }

    /** The Headwind arrow field. Shared with the preview on the settings screen. */
    static RemoteViews arrowViews(Context context, Weather.Snapshot weather, Double heading, RiderProfile profile,
            int width, int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> arrowViews(context, weather, heading, profile, width, height, theme,
                pixels));
    }

    private static RemoteViews arrowViews(Context context, Weather.Snapshot weather, Double heading,
            RiderProfile profile, int width, int height, FieldTheme theme, int pixels) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.wind_field);
        views.setTextColor(R.id.speed, theme.text);
        views.setTextColor(R.id.unit, theme.muted);
        views.setTextColor(R.id.detail, theme.muted);
        int side = Math.max(16, Math.min(height - 8, width * 2 / 5));
        // Text gets the rest of the width: about three digits and the unit on the first line, the detail below.
        int text = Math.max(40, width - side - 16);
        int big = Math.max(12, Math.min(height * 45 / 100, (int) (text / 3.4)));
        int small = Math.max(10, Math.min(big * 2 / 5, height / 6));
        views.setTextViewTextSize(R.id.speed, TypedValue.COMPLEX_UNIT_PX, big);
        views.setTextViewTextSize(R.id.unit, TypedValue.COMPLEX_UNIT_PX, small);
        if (weather == null) {
            views.setTextViewTextSize(R.id.detail, TypedValue.COMPLEX_UNIT_PX, small);
            views.setTextViewText(R.id.speed, "--");
            views.setTextViewText(R.id.unit, "");
            views.setTextViewText(R.id.detail, "Waiting for weather");
            return views;
        }
        boolean old = weather.ageMinutes() >= OLD_MINUTES;
        // A column as tall as the slot with the dial centred: the ImageView then keeps the same width whether the
        // host inflates the layout afresh or reapplies onto views sized for an earlier result.
        int column = Math.max(side, height - 4);
        FieldCanvas arrow = FieldCanvas.of(side, column, pixels);
        arrow.canvas.translate(0, (column - side) / 2f);
        drawArrow(arrow.canvas, side, weather, heading, old);
        views.setImageViewBitmap(R.id.arrow, arrow.bitmap);
        views.setTextViewText(R.id.speed, Units.speed(weather.windMetersPerSecond, profile));
        views.setTextViewText(R.id.unit, Units.speedUnit(profile));
        StringBuilder detail = new StringBuilder();
        if (heading != null) {
            double against = headwind(weather, heading);
            detail.append(against >= 0 ? "head " : "tail ").append(Units.speed(Math.abs(against), profile));
        } else {
            detail.append("from ").append(compass(weather.windFromDegrees));
        }
        detail.append(" · ").append(Units.temperature(weather.temperatureCelsius, profile));
        if (old) detail.append(" · ").append(weather.ageMinutes() / 60).append(" h old");
        // Shrink the detail line until it fits beside the arrow (an average glyph is about 0.55 em wide).
        float detailSize = Math.min(small, text / (0.55f * Math.max(8, detail.length())));
        views.setTextViewTextSize(R.id.detail, TypedValue.COMPLEX_UNIT_PX, Math.max(9, detailSize));
        views.setTextViewText(R.id.detail, detail.toString());
        return views;
    }

    /**
     * Draws where the wind blows relative to the direction of travel: up is a tailwind, down a headwind. Without a
     * heading the arrow is drawn relative to north and a small N marks the top.
     */
    static void drawArrow(Canvas canvas, int side, Weather.Snapshot weather, Double heading, boolean old) {
        float c = side / 2f;
        float r = side * 0.46f;
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(Math.max(1.5f, side * 0.03f));
        ring.setColor(0x66888888);
        canvas.drawCircle(c, c, r, ring);

        double reference = heading == null ? 0 : heading;
        double blowsToward = weather.windFromDegrees + 180;
        float rotation = (float) (blowsToward - reference);
        double against = heading == null ? 0 : Math.cos(Math.toRadians(weather.windFromDegrees - heading));
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setColor(old || heading == null ? 0xFF8A8A8A : windColor(against));

        Path path = new Path();
        float tip = -r * 0.92f;
        float tail = r * 0.80f;
        float head = r * 0.52f;
        float shaft = r * 0.22f;
        float neck = tip + r * 0.78f;
        path.moveTo(0, tip);
        path.lineTo(head, neck);
        path.lineTo(shaft, neck);
        path.lineTo(shaft, tail);
        path.lineTo(-shaft, tail);
        path.lineTo(-shaft, neck);
        path.lineTo(-head, neck);
        path.close();
        canvas.save();
        canvas.translate(c, c);
        canvas.rotate(rotation);
        canvas.drawPath(path, fill);
        canvas.restore();

        if (heading == null) {
            Paint north = new Paint(Paint.ANTI_ALIAS_FLAG);
            north.setColor(0xFF8A8A8A);
            north.setTextAlign(Paint.Align.CENTER);
            north.setTextSize(side * 0.16f);
            north.setFakeBoldText(true);
            canvas.drawText("N", c, side * 0.17f, north);
        }
    }

    /** Red for a headwind (1), amber across, green for a tailwind (-1). */
    static int windColor(double against) {
        int head = 0xFFE53935, cross = 0xFFFFA000, tail = 0xFF43A047;
        if (against >= 0) return blend(cross, head, (float) against);
        return blend(cross, tail, (float) -against);
    }

    private static int blend(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        return Color.argb(255,
                Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
                Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t),
                Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }

    /** A shower due in half an hour, for previews. */
    static Rain previewRain(long nowMillis) {
        long start = nowMillis / 1000 / Rain.SLOT_S * Rain.SLOT_S;
        long[] times = new long[24];
        double[] mm = new double[24];
        double[] shower = {0, 0, 0.05, 0.3, 0.6, 0.4, 0.15, 0.05};
        for (int i = 0; i < 24; i++) {
            times[i] = start + (long) i * Rain.SLOT_S;
            mm[i] = i < shower.length ? shower[i] : 0;
        }
        long hour = start / 3600 * 3600;
        return new Rain(times, mm, new long[] {hour, hour + 3600, hour + 7200}, new int[] {40, 70, 30});
    }

    /** The Rain forecast field: the headline, a detail line and, when there's room, bars for the next 2 hours. */
    static RemoteViews rainViews(Context context, Rain rain, long nowMillis, long fetchedAtMillis, int width,
            int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.rain_field);
            FieldCanvas f = FieldCanvas.of(Math.max(20, width - 4), Math.max(16, height - 4), pixels);
            drawRain(f.canvas, f.width, f.height, rain, nowMillis, fetchedAtMillis, theme);
            views.setImageViewBitmap(R.id.image, f.bitmap);
            return views;
        });
    }

    static void drawRain(Canvas canvas, int w, int h, Rain rain, long nowMillis, long fetchedAtMillis,
            FieldTheme theme) {
        Rain.Outlook outlook = rain == null ? null : rain.outlook(nowMillis);
        String headline = outlook == null ? "No forecast" : outlook.headline();
        String detail = outlook == null ? "needs network once" : outlook.detail();
        long ageMinutes = fetchedAtMillis <= 0 ? 0 : (nowMillis - fetchedAtMillis) / 60_000;
        if (outlook != null && outlook.kind != Rain.Kind.NONE && ageMinutes >= 30) {
            detail += " · " + Rain.duration((int) ageMinutes) + " old";
        }
        boolean bars = h >= 70 && outlook != null && outlook.kind != Rain.Kind.NONE;
        float textBottom = bars ? h * 0.52f : h;
        Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        big.setFakeBoldText(true);
        big.setColor(outlook != null && (outlook.kind == Rain.Kind.RAINING
                || (outlook.kind == Rain.Kind.LATER && outlook.minutes <= Rain.Alerter.WARN_MINUTES))
                ? rainColor(theme) : theme.text);
        float size = Math.min(textBottom * 0.5f, w / (0.58f * Math.max(6, headline.length())));
        big.setTextSize(size);
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(theme.muted);
        small.setTextSize(Math.min(size * 0.6f, w / (0.55f * Math.max(10, detail.length()))));
        float block = size + small.getTextSize() * 1.2f;
        float top = Math.max(0, (textBottom - block) / 2);
        canvas.drawText(headline, 4, top + size * 0.85f, big);
        canvas.drawText(detail, 4, top + size + small.getTextSize() * 1.05f, small);
        if (!bars) return;

        double[] next = rain.next(nowMillis / 1000, 8);
        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setColor(theme.muted);
        label.setTextSize(Math.max(9, h * 0.1f));
        float labelHeight = label.getTextSize() * 1.15f;
        float baseline = h - labelHeight - 2;
        float barTop = textBottom + 4;
        float span = baseline - barTop;
        float gap = Math.max(2, w * 0.012f);
        float bar = (w - 8 - gap * 7) / 8f;
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        Paint axis = new Paint(Paint.ANTI_ALIAS_FLAG);
        axis.setColor(theme.muted);
        axis.setStrokeWidth(Math.max(1, h * 0.012f));
        canvas.drawLine(4, baseline, w - 4, baseline, axis);
        for (int i = 0; i < next.length; i++) {
            if (Double.isNaN(next[i]) || next[i] <= 0) continue;
            // Square-root scale up to 8 mm/h so light rain still shows.
            float height = (float) Math.min(1, Math.sqrt(next[i] / 8.0)) * span;
            fill.setColor(next[i] >= Rain.WET_MM_PER_H ? rainColor(theme) : (rainColor(theme) & 0x00FFFFFF) | 0x66000000);
            float x = 4 + i * (bar + gap);
            canvas.drawRect(x, baseline - Math.max(2, height), x + bar, baseline, fill);
        }
        label.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("now", 4, h - 3, label);
        label.setTextAlign(Paint.Align.CENTER);
        canvas.drawText("1 h", w / 2f, h - 3, label);
        label.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText("2 h", w - 4, h - 3, label);
    }

    static int rainColor(FieldTheme theme) { return theme.dark ? 0xFF64B5F6 : 0xFF1E88E5; }

    static String compass(double degrees) {
        String[] names = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return names[(int) Math.round((((degrees % 360) + 360) % 360) / 45.0) % 8];
    }

    static String describe(Weather.Snapshot weather) {
        return String.format(Locale.ROOT, "%.1f m/s from %s (%.0f°), gusts %.1f m/s, %.1f°C, %d min old",
                weather.windMetersPerSecond, compass(weather.windFromDegrees), weather.windFromDegrees,
                weather.gustMetersPerSecond, weather.temperatureCelsius, weather.ageMinutes());
    }
}
