package alphaext.dynamics;

import android.content.Context;
import android.util.TypedValue;
import android.view.View;
import android.widget.RemoteViews;

import com.xcadey.sdk.RiderProfile;

import java.util.Locale;

import alphaext.common.FieldTheme;
import alphaext.common.Units;

/** The MTB Dynamics field: four cells for jumps, airtime, Grit and Flow. */
final class DynamicsField {
    private static final int[] LABELS = {R.id.label1, R.id.label2, R.id.label3, R.id.label4};
    private static final int[] VALUES = {R.id.value1, R.id.value2, R.id.value3, R.id.value4};
    private static final int[] DETAILS = {R.id.detail1, R.id.detail2, R.id.detail3, R.id.detail4};

    /** What the four cells show. */
    static final class Numbers {
        final int jumps;
        final double totalAirtime, lastAirtime, maxAirtime, lastDistance, grit60, rideGrit, flow60, rideFlow;

        Numbers(int jumps, double totalAirtime, double lastAirtime, double maxAirtime, double lastDistance,
                double grit60, double rideGrit, double flow60, double rideFlow) {
            this.jumps = jumps;
            this.totalAirtime = totalAirtime;
            this.lastAirtime = lastAirtime;
            this.maxAirtime = maxAirtime;
            this.lastDistance = lastDistance;
            this.grit60 = grit60;
            this.rideGrit = rideGrit;
            this.flow60 = flow60;
            this.rideFlow = rideFlow;
        }

        static Numbers of(RideDynamics ride) {
            synchronized (ride) {
                JumpDetector.Jump last = ride.lastJump;
                return new Numbers(ride.jumps, ride.totalAirtime, last == null ? Double.NaN : last.airtimeSeconds,
                        ride.maxAirtime, last == null ? Double.NaN : last.distanceMeters(), ride.grit60(),
                        ride.rideGrit(), ride.flow60(), ride.rideFlow());
            }
        }

        /** Numbers for previews. */
        static Numbers sample() {
            return new Numbers(4, 2.31, 0.62, 0.84, 4.1, 4.2, 3.1, 2.3, 1.9);
        }
    }

    private DynamicsField() {}

    static RemoteViews views(Context context, Numbers n, RiderProfile profile, int width, int height,
            FieldTheme theme) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.dynamics_field);
        String[] labels = {"JUMPS", "AIRTIME", "GRIT", "FLOW"};
        String[] values = {
            Integer.toString(n.jumps),
            Double.isNaN(n.lastAirtime) ? "--" : String.format(Locale.ROOT, "%.2f s", n.lastAirtime),
            number(n.grit60),
            number(n.flow60),
        };
        String[] details = {
            n.jumps == 0 ? "this ride" : String.format(Locale.ROOT, "%.1f s air", n.totalAirtime),
            Double.isNaN(n.lastAirtime) ? "no jump yet"
                    : length(n.lastDistance, profile) + " · best " + String.format(Locale.ROOT, "%.2f",
                            n.maxAirtime),
            "ride " + number(n.rideGrit),
            Double.isNaN(n.rideFlow) ? "no descent yet" : "ride " + number(n.rideFlow),
        };
        // Each cell gets half the width and half the height. The detail line goes when the slot is short.
        boolean details2 = height >= 110;
        float cellHeight = (height - 4) / 2f;
        float cellWidth = (width - 4) / 2f;
        float label = Math.max(9, Math.min(cellHeight * 0.17f, cellWidth / 9f));
        float value = Math.max(12, Math.min(cellHeight * (details2 ? 0.42f : 0.55f), cellWidth / 4.4f));
        float detail = Math.max(9, Math.min(cellHeight * 0.16f, cellWidth / 11f));
        for (int i = 0; i < 4; i++) {
            views.setTextViewText(LABELS[i], labels[i]);
            views.setTextViewText(VALUES[i], values[i]);
            views.setTextViewText(DETAILS[i], details[i]);
            views.setTextViewTextSize(LABELS[i], TypedValue.COMPLEX_UNIT_PX, label);
            views.setTextViewTextSize(VALUES[i], TypedValue.COMPLEX_UNIT_PX, value);
            views.setTextViewTextSize(DETAILS[i], TypedValue.COMPLEX_UNIT_PX, detail);
            views.setTextColor(LABELS[i], theme.muted);
            views.setTextColor(VALUES[i], theme.text);
            views.setTextColor(DETAILS[i], theme.muted);
            views.setViewVisibility(DETAILS[i], details2 ? View.VISIBLE : View.GONE);
        }
        return views;
    }

    /** A jump's length or height: tenths of a metre, or whole feet for imperial riders. */
    static String length(double meters, RiderProfile profile) {
        if (Units.imperialElevation(profile)) return String.format(Locale.ROOT, "%.0f ft", meters / 0.3048);
        return String.format(Locale.ROOT, "%.1f m", meters);
    }

    static String number(double value) {
        return Double.isNaN(value) ? "--" : String.format(Locale.ROOT, "%.1f", value);
    }
}
