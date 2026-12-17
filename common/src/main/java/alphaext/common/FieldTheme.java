package alphaext.common;

import android.content.Context;
import android.content.SharedPreferences;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.TimeZone;

/**
 * Text colours for graphical fields, which must match the XCADEY app's light or night theme. The SDK doesn't say
 * which one is on, so AUTO follows the sun like the app's "Auto (Sunrise/Sunset)" theme setting: night while the
 * sun is below the horizon at the rider's position. LIGHT and DARK are for riders who fix the app's theme.
 */
public final class FieldTheme {
    public enum Mode { AUTO, LIGHT, DARK }

    public static final FieldTheme LIGHT = new FieldTheme(false, 0xFF202020, 0xFF6B6B6B, 0xFFD32F2F);
    public static final FieldTheme DARK = new FieldTheme(true, 0xFFF2F2F2, 0xFFB4B4B4, 0xFFFF6E6E);

    private static final String PREFS = "field_theme";
    /** Sunrise and sunset are when the sun's upper edge meets the horizon, refraction included. */
    private static final double HORIZON_DEGREES = -0.833;

    public final boolean dark;
    public final int text;
    public final int muted;
    public final int warning;

    private FieldTheme(boolean dark, int text, int muted, int warning) {
        this.dark = dark;
        this.text = text;
        this.muted = muted;
        this.warning = warning;
    }

    public static Mode mode(Context context) {
        String value = prefs(context).getString("mode", Mode.AUTO.name());
        try {
            return Mode.valueOf(value);
        } catch (IllegalArgumentException e) {
            return Mode.AUTO;
        }
    }

    public static void setMode(Context context, Mode mode) {
        prefs(context).edit().putString("mode", mode.name()).apply();
    }

    /**
     * The theme for a field now. lat and lon may be null before the first fix; AUTO then uses the last position
     * seen (kept on the device, rounded to about 1 km), or a guess from the time zone if there is none.
     */
    public static FieldTheme current(Context context, Double lat, Double lon) {
        switch (mode(context)) {
            case LIGHT: return LIGHT;
            case DARK: return DARK;
            default:
        }
        SharedPreferences prefs = prefs(context);
        if (lat != null && lon != null) {
            remember(context, lat, lon);
        } else if (prefs.contains("lat")) {
            lat = (double) prefs.getFloat("lat", 0);
            lon = (double) prefs.getFloat("lon", 0);
        } else {
            double[] guess = guessPosition(TimeZone.getDefault());
            lat = guess[0];
            lon = guess[1];
        }
        return isNight(lat, lon, System.currentTimeMillis()) ? DARK : LIGHT;
    }

    /** The theme for a field drawn with a host connection: at the rider's position when the host has one. */
    public static FieldTheme current(Context context, HostLink link) {
        com.xcadey.sdk.RidingLocation location = link == null ? null : link.location();
        if (location == null) return current(context, null, null);
        return current(context, location.coordinate().latitude(), location.coordinate().longitude());
    }

    /** Keeps the rider's position, rounded to about 1 km, for AUTO before the next fix. Stays on the device. */
    public static void remember(Context context, double lat, double lon) {
        SharedPreferences prefs = prefs(context);
        float roundedLat = Math.round(lat * 100) / 100f, roundedLon = Math.round(lon * 100) / 100f;
        if (prefs.getFloat("lat", Float.NaN) != roundedLat || prefs.getFloat("lon", Float.NaN) != roundedLon) {
            prefs.edit().putFloat("lat", roundedLat).putFloat("lon", roundedLon).apply();
        }
    }

    /**
     * A rough position for before the first fix: the time zone's standard meridian, at 45° north or, in zones south
     * of the equator, 35° south. Sunrise and sunset come out within about an hour.
     */
    public static double[] guessPosition(TimeZone zone) {
        double lon = zone.getRawOffset() / 3_600_000.0 * 15;
        String id = zone.getID();
        boolean south = id.startsWith("Australia/") || id.startsWith("America/Argentina") || id.equals("America/Santiago")
                || id.equals("America/Sao_Paulo") || id.equals("America/Montevideo") || id.equals("Pacific/Auckland")
                || id.equals("Africa/Johannesburg") || id.equals("America/Lima") || id.equals("America/Asuncion");
        return new double[] {south ? -35 : 45, lon};
    }

    /** True while the sun is below the horizon at this place and time. */
    public static boolean isNight(double lat, double lon, long millis) {
        return sunElevationDegrees(lat, lon, millis) < HORIZON_DEGREES;
    }

    /** The sun's elevation above the horizon, from the low-precision formulas in the Astronomical Almanac. */
    public static double sunElevationDegrees(double lat, double lon, long millis) {
        double n = millis / 86_400_000.0 + 2440587.5 - 2451545.0; // days since J2000
        double meanLongitude = 280.460 + 0.9856474 * n;
        double anomaly = Math.toRadians(normalize(357.528 + 0.9856003 * n));
        double ecliptic = Math.toRadians(normalize(meanLongitude + 1.915 * Math.sin(anomaly)
                + 0.020 * Math.sin(2 * anomaly)));
        double obliquity = Math.toRadians(23.439 - 0.0000004 * n);
        double rightAscension = Math.atan2(Math.cos(obliquity) * Math.sin(ecliptic), Math.cos(ecliptic));
        double declination = Math.asin(Math.sin(obliquity) * Math.sin(ecliptic));
        double siderealDegrees = normalize(280.46061837 + 360.98564736629 * n + lon);
        double hourAngle = Math.toRadians(siderealDegrees) - rightAscension;
        double phi = Math.toRadians(lat);
        return Math.toDegrees(Math.asin(Math.sin(phi) * Math.sin(declination)
                + Math.cos(phi) * Math.cos(declination) * Math.cos(hourAngle)));
    }

    /** The settings-screen control for the mode; onChange runs after the rider picks one. */
    /** One row: "Field colours" and a dropdown with Auto (sunrise/sunset), Light and Dark. */
    public static LinearLayout chooser(Context context, Runnable onChange) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView label = new TextView(context);
        label.setText("Field colours");
        label.setTextSize(16);
        label.setTextColor(0xFF212121);
        row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        android.widget.Spinner spinner = new android.widget.Spinner(context);
        android.widget.ArrayAdapter<String> adapter = new android.widget.ArrayAdapter<>(context,
                android.R.layout.simple_spinner_item, new String[] {"Auto", "Light", "Dark"});
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        Mode[] modes = Mode.values();
        spinner.setSelection(mode(context).ordinal());
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(android.widget.AdapterView<?> parent, android.view.View view, int position,
                    long id) {
                if (modes[position] == mode(context)) return;
                setMode(context, modes[position]);
                onChange.run();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        row.addView(spinner);
        return row;
    }

    private static double normalize(double degrees) {
        return ((degrees % 360) + 360) % 360;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
