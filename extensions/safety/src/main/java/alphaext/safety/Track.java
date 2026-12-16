package alphaext.safety;

import java.util.ArrayList;
import java.util.List;

/**
 * Positions for live tracking: keeps one every {@link #EVERY_MS} or {@link #EVERY_M}, and says when a batch is due.
 * Batches keep the number of messages low: ntfy.sh limits anonymous senders per day.
 */
final class Track {
    static final long EVERY_MS = 30_000;
    static final double EVERY_M = 150;
    /** A batch every 3 minutes, or every minute while an alert is on. */
    static final long BATCH_MS = 180_000;
    static final long URGENT_BATCH_MS = 60_000;
    /** About 30 bytes each: well under ntfy's 4 KB message limit. */
    static final int MAX_BATCH = 60;
    static final int MAX_KEPT = 600;

    static final class Point {
        final long epochSeconds;
        final double lat;
        final double lon;

        Point(long epochSeconds, double lat, double lon) {
            this.epochSeconds = epochSeconds;
            this.lat = lat;
            this.lon = lon;
        }
    }

    private final List<Point> pending = new ArrayList<>();
    private Point last;
    private long lastAt = Long.MIN_VALUE / 2;
    private long sentAt;
    private Point latest;

    private long rideStart;

    /** now: elapsed-realtime ms; rideStart: the ride's start, epoch seconds. */
    Track(long now, long rideStart) {
        sentAt = now;
        this.rideStart = rideStart;
    }

    /** The ride's start in epoch seconds. */
    synchronized long rideStart() { return rideStart; }

    /** An earlier start learned from the ride's elapsed time, after this service restarted during a ride. */
    synchronized void startedBy(long epochSeconds) {
        if (epochSeconds > 0 && epochSeconds < rideStart) rideStart = epochSeconds;
    }

    /** The newest position seen, kept or not. */
    synchronized Point latest() { return latest; }

    synchronized void add(long now, long epochSeconds, double lat, double lon) {
        latest = new Point(epochSeconds, lat, lon);
        boolean far = last == null || Geo.distance(last.lat, last.lon, lat, lon) >= EVERY_M;
        if (now - lastAt < EVERY_MS && !far) return;
        last = latest;
        lastAt = now;
        pending.add(latest);
        if (pending.size() > MAX_KEPT) pending.remove(0);
    }

    /** The batch to send now, or null. */
    synchronized List<Point> due(long now, boolean urgent) {
        if (pending.isEmpty()) return null;
        if (now - sentAt < (urgent ? URGENT_BATCH_MS : BATCH_MS)) return null;
        return new ArrayList<>(pending.subList(0, Math.min(MAX_BATCH, pending.size())));
    }

    /** The batch from {@link #due} went out: drop it. */
    synchronized void sent(long now, List<Point> batch) {
        sentAt = now;
        pending.removeAll(batch);
    }

    /** It failed: try again after a short wait. */
    synchronized void failed(long now, boolean urgent) {
        sentAt = now - (urgent ? URGENT_BATCH_MS : BATCH_MS) + 30_000;
    }

    synchronized int pendingCount() { return pending.size(); }
}
