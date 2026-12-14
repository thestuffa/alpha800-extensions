package alphaext.service;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Service items per bike, the hours ridden on each bike and the ride being recorded. Kilometers come from the
 * bike computer's own odometer, which counts saved rides only. Hours are counted here: a finished ride's time is
 * kept as pending and added once the odometer shows the ride was saved, so deleted rides don't count.
 */
final class Ledger {
    enum Unit {
        HOURS, KM, DAYS
    }

    /** A kind of service with its usual interval. */
    static final class Kind {
        final String id;
        final String name;
        final Unit unit;
        final double interval;
        final boolean onByDefault;

        Kind(String id, String name, Unit unit, double interval, boolean onByDefault) {
            this.id = id;
            this.name = name;
            this.unit = unit;
            this.interval = interval;
            this.onByDefault = onByDefault;
        }
    }

    /** Common mountain bike service intervals: each rider sets their own in the settings. */
    static final List<Kind> CATALOGUE = Collections.unmodifiableList(java.util.Arrays.asList(
            new Kind("fork-lowers", "Fork lowers", Unit.HOURS, 50, true),
            new Kind("fork-full", "Fork full service", Unit.HOURS, 125, false),
            new Kind("shock-air", "Shock air can", Unit.HOURS, 50, true),
            new Kind("shock-full", "Shock full service", Unit.HOURS, 125, false),
            new Kind("dropper", "Dropper post", Unit.HOURS, 150, false),
            new Kind("brake-pads", "Brake pads check", Unit.HOURS, 20, true),
            new Kind("brake-bleed", "Brake bleed", Unit.DAYS, 365, false),
            new Kind("chain", "Chain wear check", Unit.KM, 500, true),
            new Kind("sealant", "Tubeless sealant", Unit.DAYS, 90, true),
            new Kind("pivots", "Pivot bearings", Unit.HOURS, 100, false)));

    static Kind kind(String id) {
        for (Kind k : CATALOGUE) if (k.id.equals(id)) return k;
        return null;
    }

    /** One service item on one bike: used = counter now minus counter at the last service. */
    static final class Item {
        final Kind kind;
        boolean on;
        double interval;
        double baseline;

        Item(Kind kind, boolean on, double interval, double baseline) {
            this.kind = kind;
            this.on = on;
            this.interval = interval;
            this.baseline = baseline;
        }
    }

    static final class Bike {
        final String id;
        String name;
        /** The host's odometer in meters, or null if it reports none. */
        Double odometer;
        boolean active;
        /** Seconds of saved rides counted on this bike. */
        double seconds;
        final Map<String, Item> items = new LinkedHashMap<>();

        Bike(String id) {
            this.id = id;
        }
    }

    /** A ride: on which bike, the odometer when it started, and its timer and distance so far. */
    static final class Ride {
        final String bikeId;
        final double startOdometer;
        /** When the ride started, to tell it from the next one. */
        final long startMillis;
        double seconds;
        double meters;

        Ride(String bikeId, double startOdometer, long startMillis) {
            this.bikeId = bikeId;
            this.startOdometer = startOdometer;
            this.startMillis = startMillis;
        }
    }

    /** What the host says about one bike. */
    static final class BikeInfo {
        final String id;
        final String name;
        final Double odometer;
        final boolean active;

        BikeInfo(String id, String name, Double odometer, boolean active) {
            this.id = id;
            this.name = name;
            this.odometer = odometer;
            this.active = active;
        }
    }

    /** One item's state for display. */
    static final class Status {
        final Bike bike;
        final Item item;
        final double used;

        Status(Bike bike, Item item, double used) {
            this.bike = bike;
            this.item = item;
            this.used = used;
        }

        double fraction() { return item.interval <= 0 ? 0 : used / item.interval; }
        boolean due() { return used >= item.interval; }
        boolean soon() { return fraction() >= 0.9; }

        /** "32 h of 50 h", "510 of 500 km", "12 of 90 days". */
        String usage(boolean imperial) {
            Unit u = item.kind.unit;
            return amount(used, u, imperial, false) + " of " + amount(item.interval, u, imperial, true);
        }

        /** "18 h left", "Due · 2 h over", "Due today". */
        String left(boolean imperial) {
            double rest = item.interval - used;
            Unit u = item.kind.unit;
            if (rest > 0) return amount(rest, u, imperial, true) + " left";
            if (-rest < (u == Unit.DAYS ? 1 : u == Unit.HOURS ? 0.5 : 5)) return "Due now";
            return "Due · " + amount(-rest, u, imperial, true) + " over";
        }
    }

    /** The bike used while the bike computer has no saved bikes: its rides count when they end. */
    static final String LOCAL_ID = "local";

    final Map<String, Bike> bikes = new LinkedHashMap<>();
    Ride current;
    Ride pending;

    /** The odometer counter shown for distance items, in km. */
    static double km(Bike bike) {
        return bike.odometer == null ? 0 : bike.odometer / 1000;
    }

    /** An item's counter now: hours ridden, km on the odometer or days, including the ride being recorded. */
    double counter(Bike bike, Unit unit, long nowMillis) {
        Ride ride = current != null && current.bikeId.equals(bike.id) ? current : null;
        switch (unit) {
            case HOURS: return (bike.seconds + (ride == null ? 0 : ride.seconds)) / 3600;
            case KM: return km(bike) + (ride == null ? 0 : ride.meters / 1000);
            default: return nowMillis / 86_400_000.0;
        }
    }

    /** Takes the host's bike list: adds new bikes with the default items, and counts a saved pending ride. */
    void update(List<BikeInfo> infos, long nowMillis) {
        for (Bike bike : bikes.values()) bike.active = false;
        if (infos.isEmpty()) {
            infos = Collections.singletonList(new BikeInfo(LOCAL_ID, "My bike",
                    bikes.containsKey(LOCAL_ID) ? bikes.get(LOCAL_ID).odometer : Double.valueOf(0), true));
        }
        for (BikeInfo info : infos) {
            if (info.id == null || info.id.isEmpty()) continue;
            Bike bike = bikes.get(info.id);
            if (bike == null) {
                bike = new Bike(info.id);
                bike.odometer = info.odometer;
                bikes.put(info.id, bike);
                for (Kind kind : CATALOGUE) {
                    bike.items.put(kind.id, new Item(kind, kind.onByDefault, kind.interval,
                            counter(bike, kind.unit, nowMillis)));
                }
            }
            if (bike.odometer == null && info.odometer != null) {
                // The odometer appeared: distance items keep what they had used.
                for (Item item : bike.items.values()) {
                    if (item.kind.unit == Unit.KM) item.baseline += info.odometer / 1000;
                }
            }
            bike.name = info.name;
            bike.odometer = info.odometer;
            bike.active = info.active;
        }
        settle();
    }

    /** Counts the pending ride's time if the odometer shows it was saved. Returns true if it did. */
    private boolean settle() {
        if (pending == null) return false;
        Bike bike = bikes.get(pending.bikeId);
        if (bike == null || bike.odometer == null || bike.odometer <= pending.startOdometer
                || bike.odometer < pending.startOdometer + pending.meters * 0.5) {
            return false;
        }
        bike.seconds += pending.seconds;
        pending = null;
        return true;
    }

    Bike active() {
        for (Bike bike : bikes.values()) if (bike.active) return bike;
        return null;
    }

    /** The bike of the ride being recorded, or the active one. */
    Bike riding() {
        Bike bike = current == null ? null : bikes.get(current.bikeId);
        return bike != null ? bike : active();
    }

    /** Rides whose start times differ by more than this are different rides. */
    static final long SAME_RIDE_MS = 120_000;

    /**
     * A ride that started at startMillis is recording on the active bike. If another ride is still counted, the
     * extension missed its end: it ends now. A pending ride whose distance never reached the odometer was
     * deleted, so it is dropped. Returns true when this ride is new.
     */
    boolean rideStarted(long startMillis) {
        if (current != null && Math.abs(current.startMillis - startMillis) <= SAME_RIDE_MS) return false;
        rideEnded();
        // By now the last ride was saved or deleted.
        if (!settle()) pending = null;
        Bike bike = active();
        if (bike == null) return false;
        current = new Ride(bike.id, bike.odometer == null ? 0 : bike.odometer, startMillis);
        return true;
    }

    void rideProgress(double seconds, double meters) {
        if (current == null) return;
        current.seconds = Math.max(current.seconds, seconds);
        current.meters = Math.max(current.meters, meters);
    }

    /**
     * The ride ended: its time waits until the odometer shows it was saved. On the local bike there is no odometer
     * to wait for, so the ride counts now.
     */
    void rideEnded() {
        if (current == null) return;
        Bike bike = bikes.get(current.bikeId);
        if (bike != null && LOCAL_ID.equals(bike.id)) {
            bike.seconds += current.seconds;
            bike.odometer = (bike.odometer == null ? 0 : bike.odometer) + current.meters;
            pending = null;
        } else {
            pending = current.seconds > 0 ? current : null;
        }
        current = null;
    }

    Status status(Bike bike, Item item, long nowMillis) {
        return new Status(bike, item, counter(bike, item.kind.unit, nowMillis) - item.baseline);
    }

    /** The items switched on for a bike, most worn first. */
    List<Status> statuses(Bike bike, long nowMillis) {
        List<Status> out = new ArrayList<>();
        if (bike == null) return out;
        for (Item item : bike.items.values()) if (item.on) out.add(status(bike, item, nowMillis));
        out.sort((a, b) -> Double.compare(b.fraction(), a.fraction()));
        return out;
    }

    List<Status> due(Bike bike, long nowMillis) {
        List<Status> out = new ArrayList<>();
        for (Status s : statuses(bike, nowMillis)) if (s.due()) out.add(s);
        return out;
    }

    /** Sets how much of an item has been used since its last service (0 when serviced now). */
    void setUsed(Bike bike, Item item, double used, long nowMillis) {
        item.baseline = counter(bike, item.kind.unit, nowMillis) - Math.max(0, used);
    }

    /** "Service due: Fork lowers" for the ride start alert, or null when nothing is due. */
    static String alertTitle(List<Status> due) {
        if (due.isEmpty()) return null;
        StringBuilder s = new StringBuilder("Service due: ").append(due.get(0).item.kind.name);
        int shown = 1;
        for (; shown < due.size(); shown++) {
            String next = ", " + due.get(shown).item.kind.name;
            if (s.length() + next.length() + 4 > 100) break;
            s.append(next);
        }
        if (shown < due.size()) s.append(" +").append(due.size() - shown);
        return s.toString();
    }

    /** "Fork lowers 52 h of 50 h · Chain wear check 510 of 500 km · Trailbike", or "52 h of 50 h · Trailbike". */
    static String alertDetail(List<Status> due, boolean imperial) {
        StringBuilder s = new StringBuilder();
        for (Status st : due) {
            if (s.length() > 0) s.append(" · ");
            // With one item the title already names it.
            if (due.size() > 1) s.append(st.item.kind.name).append(' ');
            s.append(st.usage(imperial));
        }
        Bike bike = due.isEmpty() ? null : due.get(0).bike;
        if (bike != null && !LOCAL_ID.equals(bike.id) && bike.name != null && !bike.name.isEmpty()) {
            s.append(" · ").append(due.get(0).bike.name);
        }
        return s.length() > 300 ? s.substring(0, 299) + "…" : s.toString();
    }

    static final double KM_PER_MILE = 1.609344;

    /** An amount in the unit's display form: "32 h", "510 km", "317 mi", "12 days". */
    static String amount(double value, Unit unit, boolean imperial, boolean withUnit) {
        switch (unit) {
            case HOURS: {
                String n = value < 10 && Math.abs(value - Math.round(value)) >= 0.05
                        ? String.format(Locale.ROOT, "%.1f", value) : String.format(Locale.ROOT, "%.0f", value);
                return n + " h";
            }
            case KM: {
                double shown = imperial ? value / KM_PER_MILE : value;
                String n = String.format(Locale.ROOT, "%.0f", shown);
                return withUnit ? n + (imperial ? " mi" : " km") : n;
            }
            default: {
                long days = Math.round(value);
                return withUnit ? days + (days == 1 ? " day" : " days") : String.valueOf(days);
            }
        }
    }

    JSONObject toJson() throws JSONException {
        JSONObject root = new JSONObject();
        JSONArray list = new JSONArray();
        for (Bike bike : bikes.values()) {
            JSONObject b = new JSONObject();
            b.put("id", bike.id);
            b.put("name", bike.name == null ? "" : bike.name);
            if (bike.odometer != null) b.put("odometer", bike.odometer);
            b.put("seconds", bike.seconds);
            JSONArray items = new JSONArray();
            for (Item item : bike.items.values()) {
                items.put(new JSONObject().put("kind", item.kind.id).put("on", item.on)
                        .put("interval", item.interval).put("baseline", item.baseline));
            }
            b.put("items", items);
            list.put(b);
        }
        root.put("bikes", list);
        if (current != null) root.put("current", ride(current));
        if (pending != null) root.put("pending", ride(pending));
        return root;
    }

    static Ledger fromJson(JSONObject root) {
        Ledger ledger = new Ledger();
        if (root == null) return ledger;
        JSONArray list = root.optJSONArray("bikes");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject b = list.optJSONObject(i);
            if (b == null || b.optString("id").isEmpty()) continue;
            Bike bike = new Bike(b.optString("id"));
            bike.name = b.optString("name");
            bike.odometer = b.has("odometer") ? b.optDouble("odometer") : null;
            bike.seconds = b.optDouble("seconds", 0);
            JSONArray items = b.optJSONArray("items");
            for (int j = 0; items != null && j < items.length(); j++) {
                JSONObject it = items.optJSONObject(j);
                Kind kind = it == null ? null : kind(it.optString("kind"));
                if (kind == null) continue;
                bike.items.put(kind.id, new Item(kind, it.optBoolean("on"), it.optDouble("interval", kind.interval),
                        it.optDouble("baseline", 0)));
            }
            // Kinds added in a later version start switched off, counted from now.
            for (Kind kind : CATALOGUE) {
                if (!bike.items.containsKey(kind.id)) {
                    bike.items.put(kind.id, new Item(kind, false, kind.interval,
                            ledger.counter(bike, kind.unit, System.currentTimeMillis())));
                }
            }
            ledger.bikes.put(bike.id, bike);
        }
        ledger.current = ride(root.optJSONObject("current"));
        ledger.pending = ride(root.optJSONObject("pending"));
        return ledger;
    }

    private static JSONObject ride(Ride ride) throws JSONException {
        return new JSONObject().put("bike", ride.bikeId).put("start", ride.startOdometer)
                .put("startMillis", ride.startMillis)
                .put("seconds", ride.seconds).put("meters", ride.meters);
    }

    private static Ride ride(JSONObject json) {
        if (json == null || json.optString("bike").isEmpty()) return null;
        Ride ride = new Ride(json.optString("bike"), json.optDouble("start", 0), json.optLong("startMillis", 0));
        ride.seconds = json.optDouble("seconds", 0);
        ride.meters = json.optDouble("meters", 0);
        return ride;
    }
}
