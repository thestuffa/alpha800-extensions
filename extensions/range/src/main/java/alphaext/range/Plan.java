package alphaext.range;

/** Battery at the end of the course, and when to warn about it. */
final class Plan {
    /** Warn again only after the estimate has come back this far above the reserve. */
    static final double REARM_PERCENT = 3;

    final double arrive;
    final double need;
    final double meters;
    final double climbMeters;
    /** True when the host gave no remaining climbing and the ride's own mix was used instead. */
    final boolean climbGuessed;

    private Plan(double arrive, double need, double meters, double climbMeters, boolean climbGuessed) {
        this.arrive = arrive;
        this.need = need;
        this.meters = meters;
        this.climbMeters = climbMeters;
        this.climbGuessed = climbGuessed;
    }

    /** Null without a battery reading or a remaining distance. */
    static Plan of(Energy energy, Double remainingMeters, Double remainingClimb) {
        if (energy == null || !energy.started() || remainingMeters == null || remainingMeters < 0) return null;
        boolean guessed = remainingClimb == null;
        double climb;
        if (guessed) {
            Double mix = energy.climbPerKm();
            climb = mix == null ? 0 : mix * remainingMeters / 1000;
        } else {
            climb = Math.max(0, remainingClimb);
        }
        double need = energy.need(remainingMeters, climb);
        return new Plan(energy.battery() - need, need, remainingMeters, climb, guessed);
    }

    /** Decides when to alert: once on falling under the reserve, once more on running out before the end. */
    static final class Warning {
        static final int NONE = 0;
        static final int LOW = 1;
        static final int EMPTY = 2;

        private boolean lowSent;
        private boolean emptySent;

        /** Which alert to show for this estimate, if any. */
        int check(double arrive, double reserve) {
            if (arrive >= reserve + REARM_PERCENT) {
                lowSent = false;
                emptySent = false;
                return NONE;
            }
            if (arrive < 0 && !emptySent) {
                emptySent = true;
                lowSent = true;
                return EMPTY;
            }
            if (arrive < reserve && !lowSent) {
                lowSent = true;
                return LOW;
            }
            return NONE;
        }
    }
}
