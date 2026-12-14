package alphaext.service;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.xcadey.sdk.BikeConfiguration;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The process's ledger, saved in preferences. Main thread only. */
final class Store {
    static final String PREFS = "service";
    private static final String TAG = "ServiceTracker";
    private static Ledger ledger;

    private Store() {}

    static Ledger get(Context context) {
        if (ledger == null) {
            String saved = prefs(context).getString("ledger", null);
            try {
                ledger = Ledger.fromJson(saved == null ? null : new JSONObject(saved));
            } catch (JSONException e) {
                Log.w(TAG, "Saved ledger unreadable", e);
                ledger = new Ledger();
            }
        }
        return ledger;
    }

    static void save(Context context) {
        if (ledger == null) return;
        try {
            prefs(context).edit().putString("ledger", ledger.toJson().toString()).apply();
        } catch (JSONException e) {
            Log.w(TAG, "Ledger not saved", e);
        }
    }

    static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Ledger.BikeInfo> infos(List<BikeConfiguration> bikes) {
        List<Ledger.BikeInfo> out = new ArrayList<>(bikes.size());
        for (BikeConfiguration bike : bikes) {
            out.add(new Ledger.BikeInfo(bike.id(), bike.name(), bike.odometerMeters(), bike.isActive()));
        }
        return out;
    }
}
