package alphaext.range;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.RemoteViews;

import com.xcadey.sdk.RiderProfile;

import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Units;

/** The three fields: a small title, a big value, a line under it, and for the finish a battery bar. */
final class RangeField {
    static final int OK_COLOR = 0xFF43A047;
    static final int LOW_COLOR = 0xFFFFA000;
    static final int NEED_COLOR_LIGHT = 0xFFBDBDBD;
    static final int NEED_COLOR_DARK = 0xFF5A5A5A;

    /** What one field shows. {@code battery} and {@code arrive} are set for the bar of Battery at finish. */
    static final class Card {
        String title;
        String big;
        Integer bigColor;
        String line;
        Double battery;
        Double arrive;
        boolean muted;
    }

    private RangeField() {}

    static Card message(String title, String text) {
        Card card = new Card();
        card.title = title;
        card.line = text;
        return card;
    }

    static Card finish(Plan plan, double reserve, RiderProfile profile) {
        Card card = new Card();
        card.title = "At finish";
        card.big = percent(plan.arrive);
        card.bigColor = plan.arrive < reserve ? null : plan.arrive < reserve + 10 ? LOW_COLOR : OK_COLOR;
        card.line = "needs " + percent(plan.need) + " · " + Units.distance(plan.meters, profile) + " ↑"
                + Units.elevation(plan.climbMeters, profile) + (plan.climbGuessed ? "?" : "");
        card.battery = plan.arrive + plan.need;
        card.arrive = plan.arrive;
        return card;
    }

    static Card range(Energy energy, RiderProfile profile) {
        Card card = new Card();
        card.title = "Battery left for";
        Double km = energy.kmLeft();
        Double climb = energy.climbLeft();
        if (km == null) return message(card.title, "Waiting for 1 km");
        String distance = Units.distance(km * 1000, profile);
        if (climb != null) {
            card.big = "↑" + Units.elevation(climb, profile);
            card.line = distance + " riding like so far";
        } else {
            card.big = distance;
            card.line = "riding like so far";
        }
        card.muted = !energy.settled();
        return card;
    }

    static Card use(Energy energy, Double capacityWh, RiderProfile profile) {
        Card card = new Card();
        card.title = "Battery use";
        double km = energy.meters() / 1000;
        if (km < 1) return message(card.title, "Waiting for 1 km");
        boolean imperial = Units.imperialDistance(profile);
        boolean feet = Units.imperialElevation(profile);
        double perDistance = energy.used() / (imperial ? km / 1.609344 : km);
        String distanceUnit = imperial ? "mi" : "km";
        String climbUnit = feet ? "1000 ft" : "100 m";
        double climbUnits = energy.climb() / (feet ? 304.8 : 100);
        Double perClimb = climbUnits < 0.5 ? null : energy.used() / climbUnits;
        if (capacityWh != null && capacityWh > 50) {
            double wh = capacityWh / 100;
            card.big = String.format(Locale.ROOT, "%.1f Wh/%s", perDistance * wh, distanceUnit);
            card.line = (perClimb == null ? "" : String.format(Locale.ROOT, "%.0f Wh per %s ↑ · ", perClimb * wh,
                    climbUnit)) + percent(energy.used()) + " used";
        } else {
            card.big = String.format(Locale.ROOT, "%.1f%%/%s", perDistance, distanceUnit);
            card.line = (perClimb == null ? "" : String.format(Locale.ROOT, "%.1f%% per %s ↑ · ", perClimb,
                    climbUnit)) + percent(energy.used()) + " used";
        }
        return card;
    }

    static String percent(double value) {
        return String.format(Locale.ROOT, "%.0f%%", value);
    }

    /** Samples for the field editor and the previews screen. */
    static Card sample(String fieldId) {
        Card card = new Card();
        switch (fieldId) {
            case "battery-at-finish":
                card.title = "At finish";
                card.big = "23%";
                card.bigColor = OK_COLOR;
                card.line = "needs 41% · 18 km ↑620 m";
                card.battery = 64.0;
                card.arrive = 23.0;
                return card;
            case "battery-range":
                card.title = "Battery left for";
                card.big = "↑1450 m";
                card.line = "31 km riding like so far";
                return card;
            default:
                card.title = "Battery use";
                card.big = "6.4 Wh/km";
                card.line = "13 Wh per 100 m ↑ · 36% used";
                return card;
        }
    }

    static RemoteViews views(Context context, Card card, int width, int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.range_field);
            FieldCanvas f = FieldCanvas.of(Math.max(20, width - 4), Math.max(16, height - 4), pixels);
            draw(f.canvas, f.width, f.height, card, theme);
            views.setImageViewBitmap(R.id.image, f.bitmap);
            return views;
        });
    }

    static void draw(Canvas canvas, int w, int h, Card card, FieldTheme theme) {
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(theme.muted);
        float pad = w * 0.04f;
        if (card.big == null) {
            small.setTextAlign(Paint.Align.CENTER);
            String text = card.line;
            small.setTextSize(Math.min(h * 0.3f, w / (0.55f * Math.max(8, text.length()))));
            canvas.drawText(text, w / 2f, h / 2f + small.getTextSize() * 0.35f, small);
            return;
        }
        boolean bar = card.battery != null && h >= 70;
        float textBottom = bar ? h * 0.8f : h;
        boolean showTitle = textBottom >= 60;
        Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        big.setFakeBoldText(true);
        int color = card.muted ? theme.muted : card.bigColor == null && card.arrive != null ? theme.warning
                : card.bigColor == null ? theme.text : card.bigColor;
        big.setColor(color);
        float lines = showTitle ? 3 : 2;
        small.setTextSize(Math.min(textBottom * (showTitle ? 0.2f : 0.28f),
                w / (0.55f * Math.max(10, Math.max(card.line.length(), card.title.length())))));
        big.setTextSize(Math.min(textBottom * (showTitle ? 0.42f : 0.55f), w / (0.62f * Math.max(4, card.big.length()))));
        float used = small.getTextSize() * (lines - 1) + big.getTextSize();
        float gap = (textBottom - used) / (lines + 1);
        float y = gap;
        if (showTitle) {
            canvas.drawText(card.title, pad, y + small.getTextSize() * 0.85f, small);
            y += small.getTextSize() + gap;
        }
        canvas.drawText(card.big, pad, y + big.getTextSize() * 0.85f, big);
        y += big.getTextSize() + gap;
        canvas.drawText(card.line, pad, y + small.getTextSize() * 0.85f, small);
        if (bar) drawBar(canvas, w, h, pad, card, theme, color);
    }

    /** The battery now, split into what's left at the finish (coloured) and what the rest of the course takes. */
    private static void drawBar(Canvas canvas, int w, int h, float pad, Card card, FieldTheme theme, int arriveColor) {
        float top = h * 0.84f, height = Math.max(4, h * 0.1f), radius = height / 2;
        float width = w - 2 * pad;
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setColor(theme.dark ? 0xFF2A2A2A : 0xFFEEEEEE);
        canvas.drawRoundRect(new RectF(pad, top, pad + width, top + height), radius, radius, track);
        float battery = (float) clamp(card.battery / 100);
        float arrive = (float) clamp(card.arrive / 100);
        Paint need = new Paint(Paint.ANTI_ALIAS_FLAG);
        need.setColor(theme.dark ? NEED_COLOR_DARK : NEED_COLOR_LIGHT);
        canvas.drawRoundRect(new RectF(pad, top, pad + width * battery, top + height), radius, radius, need);
        if (arrive > 0) {
            Paint left = new Paint(Paint.ANTI_ALIAS_FLAG);
            left.setColor(arriveColor);
            canvas.drawRoundRect(new RectF(pad, top, pad + Math.max(height, width * arrive), top + height), radius,
                    radius, left);
        }
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }
}
