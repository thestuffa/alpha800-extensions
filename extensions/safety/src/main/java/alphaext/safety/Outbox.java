package alphaext.safety;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Messages waiting to go out, one at a time, oldest first, retried until sent: an alert sent late is better than
 * one lost while the phone was out of signal. Waits a little longer after each failure, up to a minute.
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

    private final Deque<Entry> queue = new ArrayDeque<>();
    private boolean sending;
    private long retryAt;
    private long wait = FIRST_RETRY_MS;
    private int failures;

    synchronized void add(long now, Ntfy.Message message) {
        if (queue.size() >= MAX) queue.pollFirst();
        queue.addLast(new Entry(message, now));
    }

    /** The message to send now, or null. The caller reports back with {@link #sent} or {@link #failed}. */
    synchronized Ntfy.Message next(long now) {
        if (sending || now < retryAt) return null;
        while (!queue.isEmpty()) {
            Entry head = queue.peekFirst();
            if (head.message.priority < Ntfy.HIGH && now - head.queuedAt > STALE_MS) {
                queue.pollFirst();
                continue;
            }
            sending = true;
            return head.message;
        }
        return null;
    }

    synchronized void sent() {
        sending = false;
        queue.pollFirst();
        wait = FIRST_RETRY_MS;
        failures = 0;
        retryAt = 0;
    }

    synchronized void failed(long now) {
        sending = false;
        failures++;
        retryAt = now + wait;
        wait = Math.min(MAX_RETRY_MS, wait * 2);
    }

    synchronized int size() { return queue.size(); }

    /** Failures in a row; 0 after a success. */
    synchronized int failures() { return failures; }
}
