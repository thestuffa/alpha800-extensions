package alphaext.trails;

/**
 * Decides when to show the trail alert: once the rider has stayed on a named trail for a few seconds, and again only
 * after riding a different named trail or being away from it for a while. GPS wobble onto a neighbouring trail for
 * a moment is ignored.
 */
final class TrailAnnouncer {
    /** On a new trail this long before its name is shown. */
    static final long SETTLE_MS = 4_000;
    /** Away from the announced trail this long, coming back to it announces it again. */
    static final long FORGET_MS = 120_000;

    private String candidate;
    private long candidateSince;
    private String announced;
    private long lastOnAnnounced;

    /**
     * Called with each match: the trail being ridden, or null when off trail. Returns the trail to announce now, or
     * null. Times are a monotonic clock in milliseconds.
     */
    Trail update(long now, Trail riding) {
        String name = riding == null ? null : riding.name;
        if (name != null && name.equals(announced)) {
            lastOnAnnounced = now;
            candidate = null;
            return null;
        }
        if (announced != null && now - lastOnAnnounced > FORGET_MS) announced = null;
        if (name == null) {
            candidate = null;
            return null;
        }
        if (!name.equals(candidate)) {
            candidate = name;
            candidateSince = now;
            return null;
        }
        if (now - candidateSince < SETTLE_MS) return null;
        announced = name;
        lastOnAnnounced = now;
        candidate = null;
        return riding;
    }

    /** A new ride: forget what was announced. */
    void reset() {
        candidate = null;
        announced = null;
    }
}
