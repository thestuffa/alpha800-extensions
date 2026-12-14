package alphaext.headwind;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Open-Meteo's rain forecast for the next few hours in 15-minute steps, with the hourly chance of rain. Pure Java
 * apart from org.json, so it can be unit-tested.
 */
final class Rain {
    /** Slot length in seconds. */
    static final int SLOT_S = 900;
    /** Rain lighter than this (mm/h) counts as dry: a few drops don't need a warning. */
    static final double WET_MM_PER_H = 0.3;

    enum Kind { NONE, DRY, LATER, RAINING }

    /** What the rider needs to know now. */
    static final class Outlook {
        final Kind kind;
        /** LATER: minutes until it starts. RAINING: minutes until it stops, or -1 if not within the forecast. */
        final int minutes;
        /** Heaviest rain in mm/h over the coming (or current) shower. */
        final double peakMmPerHour;
        /** Chance of rain in percent when it starts, or -1 if unknown. */
        final int chance;
        /** Minutes the forecast still covers. */
        final int horizonMinutes;

        Outlook(Kind kind, int minutes, double peak, int chance, int horizon) {
            this.kind = kind;
            this.minutes = minutes;
            this.peakMmPerHour = peak;
            this.chance = chance;
            this.horizonMinutes = horizon;
        }

        /** The headline, e.g. "Rain in 25 min", "Raining", "Dry for 5 h". */
        String headline() {
            switch (kind) {
                case LATER: return "Rain in " + duration(minutes);
                case RAINING: return "Raining";
                case DRY: return "Dry for " + duration(horizonMinutes);
                default: return "No forecast";
            }
        }

        /** The alert's title, drawn large so kept short: "🌧️ 10 min" or "🌧️ Now". */
        String alertTitle() {
            String cloud = "\uD83C\uDF27\uFE0F ";
            return kind == Kind.RAINING ? cloud + "Now" : cloud + duration(minutes);
        }

        /** The alert's second line, kept short: "light · 70%", "heavy" or "stops in 40 min". */
        String alertDetail() {
            switch (kind) {
                case LATER: return chance >= 0 ? intensity(peakMmPerHour) + " · " + chance + "%"
                        : intensity(peakMmPerHour);
                case RAINING: return minutes >= 0 ? "stops in " + duration(minutes) : intensity(peakMmPerHour);
                default: return null;
            }
        }

        /** The second line, e.g. "light, 1.2 mm/h · 70%" or "stops in 40 min". */
        String detail() {
            switch (kind) {
                case LATER: {
                    String s = intensity(peakMmPerHour) + ", " + rate(peakMmPerHour) + " mm/h";
                    return chance >= 0 ? s + " · " + chance + "%" : s;
                }
                case RAINING:
                    return (minutes >= 0 ? "stops in " + duration(minutes) : "for " + duration(horizonMinutes) + "+")
                            + " · " + rate(peakMmPerHour) + " mm/h";
                case DRY: return "no rain forecast";
                default: return "";
            }
        }
    }

    /** Start of each 15-minute slot, in Unix seconds. */
    final long[] times;
    /** Rain in each slot, in mm per 15 minutes. */
    final double[] mm;
    final long[] hourTimes;
    final int[] chances;

    Rain(long[] times, double[] mm, long[] hourTimes, int[] chances) {
        this.times = times;
        this.mm = mm;
        this.hourTimes = hourTimes;
        this.chances = chances;
    }

    /** Reads the minutely_15 and hourly blocks of an Open-Meteo answer asked with timeformat=unixtime. */
    static Rain parse(JSONObject root) throws org.json.JSONException {
        JSONObject q = root.getJSONObject("minutely_15");
        JSONArray t = q.getJSONArray("time"), p = q.getJSONArray("precipitation");
        long[] times = new long[t.length()];
        double[] mm = new double[t.length()];
        for (int i = 0; i < times.length; i++) {
            times[i] = t.getLong(i);
            mm[i] = p.isNull(i) ? 0 : p.getDouble(i);
        }
        long[] hourTimes = new long[0];
        int[] chances = new int[0];
        JSONObject h = root.optJSONObject("hourly");
        if (h != null && h.has("precipitation_probability")) {
            JSONArray ht = h.getJSONArray("time"), hp = h.getJSONArray("precipitation_probability");
            hourTimes = new long[ht.length()];
            chances = new int[ht.length()];
            for (int i = 0; i < hourTimes.length; i++) {
                hourTimes[i] = ht.getLong(i);
                chances[i] = hp.isNull(i) ? -1 : hp.getInt(i);
            }
        }
        return new Rain(times, mm, hourTimes, chances);
    }

    /** The forecast as JSON in the same shape as Open-Meteo's, to store it between rides. */
    String toJson() {
        try {
            JSONObject q = new JSONObject().put("time", longs(times)).put("precipitation", doubles(mm));
            JSONObject h = new JSONObject().put("time", longs(hourTimes)).put("precipitation_probability", ints(chances));
            return new JSONObject().put("minutely_15", q).put("hourly", h).toString();
        } catch (org.json.JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Rain rate in mm/h of slot i. */
    double rate(int i) { return mm[i] * 4; }

    boolean wet(int i) { return rate(i) >= WET_MM_PER_H; }

    /** The slot containing the time, or -1 if the forecast hasn't started or is over. */
    int slot(long nowSeconds) {
        for (int i = 0; i < times.length; i++) {
            if (nowSeconds >= times[i] && nowSeconds < times[i] + SLOT_S) return i;
        }
        return -1;
    }

    /** Rain in mm/h for each of the next n slots from now; NaN past the forecast. */
    double[] next(long nowSeconds, int n) {
        double[] out = new double[n];
        int first = slot(nowSeconds);
        for (int k = 0; k < n; k++) {
            int i = first + k;
            out[k] = first < 0 || i >= times.length ? Double.NaN : rate(i);
        }
        return out;
    }

    Outlook outlook(long nowMillis) {
        long now = nowMillis / 1000;
        int first = slot(now);
        if (first < 0) return new Outlook(Kind.NONE, 0, 0, -1, 0);
        int horizon = (int) ((times[times.length - 1] + SLOT_S - now) / 60);
        if (wet(first)) {
            int end = first;
            double peak = 0;
            while (end < times.length && wet(end)) peak = Math.max(peak, rate(end++));
            int stops = end >= times.length ? -1 : (int) Math.max(0, (times[end] - now) / 60);
            return new Outlook(Kind.RAINING, stops, peak, chance(times[first]), horizon);
        }
        for (int i = first + 1; i < times.length; i++) {
            if (!wet(i)) continue;
            double peak = 0;
            for (int j = i; j < times.length && wet(j); j++) peak = Math.max(peak, rate(j));
            int starts = (int) Math.max(0, (times[i] - now) / 60);
            return new Outlook(Kind.LATER, starts, peak, chance(times[i]), horizon);
        }
        return new Outlook(Kind.DRY, 0, 0, -1, horizon);
    }

    /** The hourly chance of rain for the hour containing the time, or -1. */
    int chance(long seconds) {
        for (int i = 0; i < hourTimes.length; i++) {
            if (seconds >= hourTimes[i] && seconds < hourTimes[i] + 3600) return chances[i];
        }
        return -1;
    }

    static String duration(int minutes) {
        if (minutes < 60) return minutes + " min";
        int h = minutes / 60, m = minutes % 60;
        if (h >= 3 || m < 8) return h + " h";
        return String.format(Locale.ROOT, "%d h %02d", h, m);
    }

    static String rate(double mmPerHour) {
        return String.format(Locale.ROOT, mmPerHour < 10 ? "%.1f" : "%.0f", mmPerHour);
    }

    /** Met Office words: light below 2.5 mm/h, moderate below 7.6, heavy above. */
    static String intensity(double mmPerHour) {
        if (mmPerHour < 2.5) return "light";
        if (mmPerHour < 7.6) return "moderate";
        return "heavy";
    }

    private static JSONArray longs(long[] values) {
        JSONArray a = new JSONArray();
        for (long v : values) a.put(v);
        return a;
    }

    private static JSONArray doubles(double[] values) throws org.json.JSONException {
        JSONArray a = new JSONArray();
        for (double v : values) a.put(v);
        return a;
    }

    private static JSONArray ints(int[] values) {
        JSONArray a = new JSONArray();
        for (int v : values) a.put(v);
        return a;
    }

    /**
     * Decides when to warn: once when rain is due within {@link #WARN_MINUTES} or has started, then again only after
     * the forecast has been dry for a while (no rain within an hour).
     */
    static final class Alerter {
        static final int WARN_MINUTES = 30;
        static final int REARM_MINUTES = 60;
        private boolean armed = true;

        /** The outlook to announce now, or null. */
        Outlook update(Outlook outlook) {
            if (outlook == null || outlook.kind == Kind.NONE) return null;
            boolean soon = outlook.kind == Kind.RAINING
                    || (outlook.kind == Kind.LATER && outlook.minutes <= WARN_MINUTES);
            if (armed && soon) {
                armed = false;
                return outlook;
            }
            if (outlook.kind == Kind.DRY || (outlook.kind == Kind.LATER && outlook.minutes > REARM_MINUTES)) {
                armed = true;
            }
            return null;
        }

        void reset() { armed = true; }
    }
}
