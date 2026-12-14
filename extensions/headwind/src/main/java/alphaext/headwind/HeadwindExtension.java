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
import com.xcadey.sdk.FieldViewConfig;
import com.xcadey.sdk.GraphicFieldConfig;
import com.xcadey.sdk.NumericFieldConfig;
import com.xcadey.sdk.RiderProfile;
import com.xcadey.sdk.RidingLocation;
import com.xcadey.sdk.RideMetrics;
import com.xcadey.sdk.XcadeyExtension;

import java.util.EnumSet;
import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.Units;

public final class HeadwindExtension extends XcadeyExtension implements HostLink.Observer {
    static final EnumSet<ConfigurationListener.Scope> SCOPES =
            EnumSet.of(ConfigurationListener.Scope.RIDING_LOCATION, ConfigurationListener.Scope.RIDER_PROFILE);
    private static final long OLD_MINUTES = 60;

    private volatile HostLink link;

    @Override
    protected String extensionId() {
        return "headwind";
    }

    @Override
    public void onCreate() {
        super.onCreate();
        Weather.restore(this);
        link = HostLink.acquire(this, SCOPES, false, this);
    }

    @Override
    public void onDestroy() {
        link.release(this);
        super.onDestroy();
    }

    @Override
    public void onHostChanged(HostLink link) {
        Heading.update(link.location());
        if (link.location() != null) {
            FieldTheme.remember(this, link.location().coordinate().latitude(),
                    link.location().coordinate().longitude());
        }
        Weather.refreshIfNeeded(this, link, false);
    }

    @Override
    protected FieldValue evaluateField(String fieldId, RideMetrics metrics, FieldViewConfig config) {
        boolean preview = config.isPreview();
        Weather.Snapshot weather = preview
                ? new Weather.Snapshot(4.5, 30, 8.1, 18, 0, 0, System.currentTimeMillis())
                : Weather.current();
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
