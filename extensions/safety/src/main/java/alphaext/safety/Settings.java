package alphaext.safety;

import android.content.Context;
import android.content.SharedPreferences;

import java.security.SecureRandom;

/** The rider's choices and the contact link, shared by the service and the settings screen. */
final class Settings {
    static final String PREFS = "safety";
    static final String CRASH = "crash";
    static final String TRACK = "track";
    private static final String TOPIC = "topic";
    private static final String SENSITIVITY = "sensitivity";
    private static final String SOUND_OFF = "sound_off";

    private Settings() {}

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** The ntfy topic; made on first use. */
    static synchronized String topic(Context context) {
        SharedPreferences prefs = prefs(context);
        String topic = prefs.getString(TOPIC, null);
        if (!Ntfy.validTopic(topic)) {
            topic = Ntfy.newTopic(new SecureRandom());
            prefs.edit().putString(TOPIC, topic).apply();
        }
        return topic;
    }

    /** A new link: whoever had the old one stops getting messages. */
    static synchronized String newTopic(Context context) {
        String topic = Ntfy.newTopic(new SecureRandom());
        prefs(context).edit().putString(TOPIC, topic).apply();
        return topic;
    }

    /** The page the contact opens: live map, alerts and how to get them on their phone. */
    static String link(String topic) {
        return BuildConfig.TRACK_URL + "#" + topic;
    }

    static boolean crash(Context context) {
        return prefs(context).getBoolean(CRASH, true);
    }

    static boolean track(Context context) {
        return prefs(context).getBoolean(TRACK, true);
    }

    static CrashDetector.Sensitivity sensitivity(Context context) {
        try {
            return CrashDetector.Sensitivity.valueOf(prefs(context).getString(SENSITIVITY, "MEDIUM"));
        } catch (IllegalArgumentException e) {
            return CrashDetector.Sensitivity.MEDIUM;
        }
    }

    /** XCADEY refused a beep because its Sound setting is off. */
    static boolean soundOff(Context context) {
        return prefs(context).getBoolean(SOUND_OFF, false);
    }

    static void setSoundOff(Context context, boolean off) {
        if (soundOff(context) != off) prefs(context).edit().putBoolean(SOUND_OFF, off).apply();
    }

    static void setSensitivity(Context context, CrashDetector.Sensitivity value) {
        prefs(context).edit().putString(SENSITIVITY, value.name()).apply();
    }
}
