package alphaext.range;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Settings, past rides per bike for learning, and the ride in progress in case the service is restarted. */
final class Store {
    static final String PREFS = "range";
    static final int[] RESERVES = {5, 10, 15, 20, 25, 30};
    static final int DEFAULT_RESERVE = 10;
    /** Past rides kept per bike: recent rides say most about the bike and the rider now. */
    static final int KEEP_RIDES = 20;
    /** Two readings of a ride's start time this close are the same ride. */
    static final long SAME_RIDE_MS = 30_000;

    private Store() {}

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean alert(Context context) { return prefs(context).getBoolean("alert", true); }

    static int reserve(Context context) { return prefs(context).getInt("reserve", DEFAULT_RESERVE); }

    static void setReserve(Context context, int percent) { prefs(context).edit().putInt("reserve", percent).apply(); }

    static List<Energy.Ride> rides(Context context, String bike) {
        return decode(prefs(context).getString("rides:" + bike, null));
    }

    static void addRide(Context context, String bike, Energy.Ride ride) {
        List<Energy.Ride> rides = rides(context, bike);
        rides.add(ride);
        while (rides.size() > KEEP_RIDES) rides.remove(0);
        prefs(context).edit().putString("rides:" + bike, encode(rides)).apply();
    }

    /** The ride in progress, saved under its start time and bike. */
    static void saveRide(Context context, long start, String bike, double[] state) {
        JSONArray values = new JSONArray();
        try {
            for (double v : state) values.put(Double.isNaN(v) ? JSONObject.NULL : v);
            JSONObject json = new JSONObject().put("start", start).put("bike", bike).put("state", values);
            prefs(context).edit().putString("ride", json.toString()).apply();
        } catch (JSONException e) {
            // Not saved: the ride starts over if the service is restarted.
        }
    }

    /** The saved state of the ride that started at {@code start} on {@code bike}, or null. */
    static double[] savedRide(Context context, long start, String bike) {
        String text = prefs(context).getString("ride", null);
        if (text == null) return null;
        try {
            JSONObject json = new JSONObject(text);
            if (Math.abs(json.getLong("start") - start) > SAME_RIDE_MS || !bike.equals(json.getString("bike"))) {
                return null;
            }
            JSONArray values = json.getJSONArray("state");
            double[] state = new double[values.length()];
            for (int i = 0; i < state.length; i++) state[i] = values.isNull(i) ? Double.NaN : values.getDouble(i);
            return state;
        } catch (JSONException e) {
            return null;
        }
    }

    static void clearRide(Context context) { prefs(context).edit().remove("ride").apply(); }

    static String encode(List<Energy.Ride> rides) {
        JSONArray array = new JSONArray();
        try {
            for (Energy.Ride ride : rides) {
                array.put(new JSONArray().put(Math.round(ride.meters)).put(Math.round(ride.climbMeters))
                        .put(Math.round(ride.usedPercent * 10) / 10.0));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return array.toString();
    }

    static List<Energy.Ride> decode(String text) {
        List<Energy.Ride> rides = new ArrayList<>();
        if (text == null) return rides;
        try {
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONArray r = array.getJSONArray(i);
                rides.add(new Energy.Ride(r.getDouble(0), r.getDouble(1), r.getDouble(2)));
            }
        } catch (JSONException e) {
            rides.clear();
        }
        return rides;
    }
}
