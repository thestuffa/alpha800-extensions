package alphaext.safety;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Messages waiting to go out, one at a time, retried until sent: an alert sent late is better than one lost while
 * out of signal. Alerts and "I'm OK" go first, in the order they happened, then the rest, oldest first. Waits a little longer after each failure, up to a
 * minute. Times are wall-clock milliseconds, so a saved outbox still makes sense after a restart.
 */
final class Outbox {
    static final long FIRST_RETRY_MS = 10_000;
    static final long MAX_RETRY_MS = 60_000;
    /** Old low-priority messages are dropped rather than sent hours late. */
    static final long STALE_MS = 30 * 60_000;
    static final int MAX = 50;

    private static final class Entry {
        final Ntfy.Message message;
        final long queuedAt;

        Entry(Ntfy.Message message, long queuedAt) {
            this.message = message;
            this.queuedAt = queuedAt;
        }
    }

    private final List<Entry> queue = new ArrayList<>();
    private Entry sending;
    private long retryAt;
    private long wait = FIRST_RETRY_MS;
    private int failures;
    /** Called after every change, to save it. */
    private Runnable onChange;

    synchronized void onChange(Runnable onChange) { this.onChange = onChange; }

    private void changed() {
        if (onChange != null) onChange.run();
    }

    synchronized void add(long now, Ntfy.Message message) {
        if (queue.size() >= MAX) drop();
        queue.add(new Entry(message, now));
        changed();
    }

    /** The message to send now, or null. The caller reports back with {@link #sent} or {@link #failed}. */
    synchronized Ntfy.Message next(long now) {
        if (sending != null || now < retryAt) return null;
        Entry best = null;
        boolean dropped = false;
        for (Iterator<Entry> it = queue.iterator(); it.hasNext(); ) {
            Entry entry = it.next();
            if (entry.message.priority < Ntfy.HIGH && now - entry.queuedAt > STALE_MS) {
                it.remove();
                dropped = true;
            } else if (best == null || alert(entry) && !alert(best)) {
                best = entry;
            }
        }
        if (dropped) changed();
        sending = best;
        return best == null ? null : best.message;
    }

    private static boolean alert(Entry entry) {
        return entry.message.priority >= Ntfy.HIGH;
    }

    /** Full: drops the oldest that isn't an alert, or else the oldest. */
    private void drop() {
        Entry victim = null;
        for (Entry entry : queue) {
            if (entry == sending) continue;
            if (victim == null || alert(victim) && !alert(entry)) victim = entry;
        }
        if (victim != null) queue.remove(victim);
    }

    synchronized void sent() {
        queue.remove(sending);
        sending = null;
        changed();
        wait = FIRST_RETRY_MS;
        failures = 0;
        retryAt = 0;
    }

    synchronized void failed(long now) {
        sending = null;
        failures++;
        retryAt = now + wait;
        wait = Math.min(MAX_RETRY_MS, wait * 2);
    }

    /** The answer for the message being sent won't come: it stays queued, to be sent again. */
    synchronized void abandon() {
        sending = null;
    }

    synchronized int size() { return queue.size(); }

    synchronized String toJson() {
        try {
            JSONArray array = new JSONArray();
            for (Entry entry : queue) {
                Ntfy.Message m = entry.message;
                array.put(new JSONObject().put("topic", m.topic).put("title", m.title == null ? "" : m.title)
                        .put("body", m.body).put("priority", m.priority).put("tag", m.tag == null ? "" : m.tag)
                        .put("click", m.click == null ? "" : m.click).put("at", entry.queuedAt));
            }
            return array.toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Adds the messages saved by {@link #toJson}; ignores what it can't read. */
    synchronized void load(String json) {
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length() && queue.size() < MAX; i++) {
                JSONObject o = array.getJSONObject(i);
                queue.add(new Entry(new Ntfy.Message(o.getString("topic"), empty(o.getString("title")),
                        o.getString("body"), o.getInt("priority"), empty(o.getString("tag")),
                        empty(o.getString("click"))), o.getLong("at")));
            }
        } catch (JSONException e) {
            // A damaged file: keep what was read.
        }
    }

    private static String empty(String s) {
        return s.isEmpty() ? null : s;
    }

    /** Failures in a row; 0 after a success. */
    synchronized int failures() { return failures; }
}
