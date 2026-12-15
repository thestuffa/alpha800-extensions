package alphaext.headwind;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.os.SystemClock;

import com.xcadey.sdk.MapCoordinate;
import com.xcadey.sdk.OperationResult;
import com.xcadey.sdk.RidingLocation;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Locale;

import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;

/**
 * Current weather at the rider's position from Open-Meteo, fetched through the bike computer's network
 * (Wi-Fi or the phone link). Positions are rounded to about 1 km before they leave the device.
 */
final class Weather {
    static final class Snapshot {
        final double windMetersPerSecond;
        /** Meteorological direction: where the wind comes from, clockwise from north. */
        final double windFromDegrees;
        final double gustMetersPerSecond;
        final double temperatureCelsius;
        final double latitude;
        final double longitude;
        /** Wall-clock time of the fetch. */
        final long fetchedAtMillis;

        Snapshot(double wind, double from, double gust, double temperature, double latitude, double longitude,
                long fetchedAtMillis) {
            this.windMetersPerSecond = wind;
            this.windFromDegrees = from;
            this.gustMetersPerSecond = gust;
            this.temperatureCelsius = temperature;
            this.latitude = latitude;
            this.longitude = longitude;
            this.fetchedAtMillis = fetchedAtMillis;
        }

        long ageMinutes() { return (System.currentTimeMillis() - fetchedAtMillis) / 60_000; }
    }

    private static final long REFRESH_MS = 15 * 60_000;
    private static final long RETRY_MS = 2 * 60_000;
    private static final float REFRESH_DISTANCE_M = 3_000;
    private static final String PREFS = "weather";

    private static volatile Snapshot current;
    private static volatile Rain rain;
    /** Told on the main thread when a new forecast arrives. */
    static volatile Runnable onUpdate;
    private static volatile String lastResult = "No request yet";
    private static boolean loaded;
    private static boolean fetching;
    private static long lastAttemptElapsed = -RETRY_MS;

    private Weather() {}

    static Snapshot current() { return current; }

    /** The rain forecast from the last fetch, kept between rides: it stays useful for a few hours. */
    static Rain rain() { return rain; }

    static String lastResult() { return lastResult; }

    /** Debug builds only: replaces the forecast with a made-up one, as if it had just arrived. */
    static void simulate(Rain fake) {
        rain = fake;
        lastResult = "Simulated rain forecast";
        Runnable listener = onUpdate;
        if (listener != null) listener.run();
    }

    /** Loads the last stored snapshot so a rebound field has something to show at once. */
    static synchronized void restore(Context context) {
        if (loaded) return;
        loaded = true;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (!prefs.contains("fetchedAt")) return;
        try {
            String stored = prefs.getString("rain", null);
            if (stored != null) rain = Rain.parse(new JSONObject(stored));
        } catch (Exception ignored) {
            // An unreadable old forecast is simply dropped.
        }
        current = new Snapshot(prefs.getFloat("wind", 0), prefs.getFloat("from", 0), prefs.getFloat("gust", 0),
                prefs.getFloat("temperature", 0), prefs.getFloat("latitude", 0), prefs.getFloat("longitude", 0),
                prefs.getLong("fetchedAt", 0));
    }

    /** Fetches when there is no recent weather for this area. Main thread. */
    static void refreshIfNeeded(Context context, HostLink link, boolean force) {
        RidingLocation location = link.location();
        if (!link.ready() || location == null || fetching) return;
        MapCoordinate here = location.coordinate();
        Snapshot last = current;
        if (!force && last != null) {
            float[] moved = new float[1];
            Location.distanceBetween(last.latitude, last.longitude, here.latitude(), here.longitude(), moved);
            boolean fresh = System.currentTimeMillis() - last.fetchedAtMillis < REFRESH_MS;
            if (fresh && moved[0] < REFRESH_DISTANCE_M) return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && now - lastAttemptElapsed < RETRY_MS) return;
        fetch(context, link, here.latitude(), here.longitude());
    }

    /** Requests the weather for a position, rounded to two decimals. Main thread. */
    static void fetch(Context context, HostLink link, double latitude, double longitude) {
        if (!link.ready() || fetching) return;
        lastAttemptElapsed = SystemClock.elapsedRealtime();
        fetching = true;
        double lat = Math.round(latitude * 100) / 100.0;
        double lon = Math.round(longitude * 100) / 100.0;
        String url = String.format(Locale.ROOT, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f"
                + "&current=temperature_2m,wind_speed_10m,wind_direction_10m,wind_gusts_10m&wind_speed_unit=ms"
                + "&minutely_15=precipitation&forecast_minutely_15=24&hourly=precipitation_probability"
                + "&forecast_hours=7&timeformat=unixtime",
                lat, lon);
        Context app = context.getApplicationContext();
        link.system().makeHttpRequest("GET", url, Collections.singletonMap("Accept", "application/json"), null,
                false, result -> {
                    fetching = false;
                    Grants.result(app, Grant.NETWORK, result);
                    handle(app, result, lat, lon);
                });
    }

    private static void handle(Context context, OperationResult result, double lat, double lon) {
        if (result.status() != OperationResult.Status.OK) {
            lastResult = "Request failed: " + result.status();
            return;
        }
        if (result.httpStatusCode() != 200) {
            lastResult = "Open-Meteo answered HTTP " + result.httpStatusCode();
            return;
        }
        try {
            JSONObject root = new JSONObject(new String(result.httpBody(), StandardCharsets.UTF_8));
            JSONObject now = root.getJSONObject("current");
            Rain nextRain = root.has("minutely_15") ? Rain.parse(root) : null;
            Snapshot next = new Snapshot(now.getDouble("wind_speed_10m"), now.getDouble("wind_direction_10m"),
                    now.optDouble("wind_gusts_10m", now.getDouble("wind_speed_10m")),
                    now.getDouble("temperature_2m"), lat, lon, System.currentTimeMillis());
            current = next;
            if (nextRain != null) rain = nextRain;
            lastResult = "Updated via " + result.httpTransport();
            SharedPreferences.Editor edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit();
            if (nextRain != null) edit.putString("rain", nextRain.toJson());
            edit
                    .putFloat("wind", (float) next.windMetersPerSecond)
                    .putFloat("from", (float) next.windFromDegrees)
                    .putFloat("gust", (float) next.gustMetersPerSecond)
                    .putFloat("temperature", (float) next.temperatureCelsius)
                    .putFloat("latitude", (float) lat)
                    .putFloat("longitude", (float) lon)
                    .putLong("fetchedAt", next.fetchedAtMillis)
                    .apply();
            Runnable listener = onUpdate;
            if (listener != null) listener.run();
        } catch (Exception e) {
            lastResult = "Unexpected answer: " + e.getMessage();
        }
    }
}
