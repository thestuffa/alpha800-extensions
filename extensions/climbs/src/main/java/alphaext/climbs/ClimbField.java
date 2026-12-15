package alphaext.climbs;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.RemoteViews;

import com.xcadey.sdk.RiderProfile;

import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Units;

/** The Next climb field: the climb's numbers on top and the road ahead's profile below, climbs shaded by grade. */
final class ClimbField {
    private ClimbField() {}

    /** Same colours as Next Descent's, by grade in percent. */
    static int gradeColor(double grade) {
        if (grade < 2) return 0xFF66BB6A;
        if (grade < 4) return 0xFFC0CA33;
        if (grade < 6) return 0xFFFDD835;
        if (grade < 8) return 0xFFFB8C00;
        if (grade < 10) return 0xFFE53935;
        return 0xFF8E0000;
    }

    /** What the top of the field says: a small title, a big number and a detail line. */
    static String[] text(Profile profile, RiderProfile rider) {
        Profile.Climb climb = profile.next();
        if (climb == null) {
            return new String[] {"No climb", "", "next " + Units.distance(profile.length(), rider)};
        }
        boolean unsure = !Double.isNaN(profile.unsureFrom) && climb.start > profile.unsureFrom;
        String detail = Units.distance(climb.length(), rider) + " · " + percent(climb.grade()) + " · max "
                + percent(climb.steepest);
        if (Profile.onClimb(climb)) {
            return new String[] {"To the top", "↑" + Units.elevation(climb.gain, rider), detail};
        }
        return new String[] {"Climb in " + Units.distance(climb.start, rider) + (unsure ? "?" : ""),
                "↑" + Units.elevation(climb.gain, rider), detail};
    }

    static String percent(double fraction) {
        return String.format(Locale.ROOT, "%.0f%%", fraction * 100);
    }

    static RemoteViews views(Context context, Profile profile, String message, RiderProfile rider, int width,
            int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.climb_field);
            FieldCanvas f = FieldCanvas.of(Math.max(20, width - 4), Math.max(16, height - 4), pixels);
            if (profile == null) drawMessage(f.canvas, f.width, f.height, message, theme);
            else draw(f.canvas, f.width, f.height, profile, rider, theme);
            views.setImageViewBitmap(R.id.image, f.bitmap);
            return views;
        });
    }

    private static void drawMessage(Canvas canvas, int w, int h, String message, FieldTheme theme) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(theme.muted);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(Math.min(h * 0.3f, w / (0.55f * Math.max(8, message.length()))));
        canvas.drawText(message, w / 2f, h / 2f + paint.getTextSize() * 0.35f, paint);
    }

    static void draw(Canvas canvas, int w, int h, Profile profile, RiderProfile rider, FieldTheme theme) {
        String[] text = text(profile, rider);
        boolean graph = h >= 90 && profile.distance.length > 1;
        float textBottom = graph ? h * 0.5f : h;
        float pad = w * 0.04f;
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(theme.muted);
        Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        big.setFakeBoldText(true);
        Profile.Climb climb = profile.next();
        big.setColor(climb == null ? theme.muted : theme.text);
        // Title and number on one line, the detail under them.
        big.setTextSize(Math.min(textBottom * 0.55f, w / (0.6f * Math.max(6, text[1].length() + text[0].length() * 0.6f))));
        small.setTextSize(Math.min(big.getTextSize() * 0.6f, w / (0.55f * Math.max(12, text[2].length()))));
        float gap = (textBottom - big.getTextSize() - small.getTextSize()) / 3;
        float y1 = gap + big.getTextSize() * 0.85f;
        canvas.drawText(text[0], pad, y1, small);
        float titleWidth = small.measureText(text[0]);
        if (!text[1].isEmpty()) canvas.drawText(text[1], pad + titleWidth + w * 0.03f, y1, big);
        canvas.drawText(text[2], pad, y1 + gap + small.getTextSize(), small);
        if (graph) drawProfile(canvas, pad, h * 0.55f, w - pad, h - 2, profile, theme);
    }

    /** The profile from the rider (left) to the end of the road ahead (right). */
    private static void drawProfile(Canvas canvas, float left, float top, float right, float bottom, Profile p,
            FieldTheme theme) {
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (double e : p.elevation) {
            min = Math.min(min, e);
            max = Math.max(max, e);
        }
        double span = Math.max(40, max - min);
        double length = Math.max(1, p.length());
        float width = right - left, height = bottom - top;
        int n = p.distance.length;
        float[] x = new float[n], y = new float[n];
        for (int i = 0; i < n; i++) {
            x[i] = left + (float) (p.distance[i] / length) * width;
            y[i] = bottom - (float) ((p.elevation[i] - min) / span) * height * 0.9f;
        }
        Paint fill = new Paint();
        fill.setStyle(Paint.Style.FILL);
        int base = theme.dark ? 0xFF3A3A3A : 0xFFDDDDDD;
        int over = (int) Math.max(1, Math.round(Profile.STEEP_OVER_M / Profile.STEP_M / 2));
        for (int i = 0; i + 1 < n; i++) {
            int color = base;
            for (Profile.Climb c : p.climbs) {
                if (p.distance[i] >= c.start && p.distance[i] < c.end) {
                    int a = Math.max(0, i - over), b = Math.min(n - 1, i + over);
                    double grade = (p.elevation[b] - p.elevation[a]) / (p.distance[b] - p.distance[a]) * 100;
                    color = gradeColor(grade);
                    break;
                }
            }
            if (!Double.isNaN(p.unsureFrom) && p.distance[i] >= p.unsureFrom) color = (color & 0x00FFFFFF) | 0x66000000;
            fill.setColor(color);
            Path column = new Path();
            column.moveTo(x[i], bottom);
            column.lineTo(x[i], y[i]);
            column.lineTo(x[i + 1], y[i + 1]);
            column.lineTo(x[i + 1], bottom);
            column.close();
            canvas.drawPath(column, fill);
        }
        Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        line.setColor(theme.text);
        line.setStrokeWidth(Math.max(1.5f, height / 40));
        line.setStyle(Paint.Style.STROKE);
        Path outline = new Path();
        outline.moveTo(x[0], y[0]);
        for (int i = 1; i < n; i++) outline.lineTo(x[i], y[i]);
        canvas.drawPath(outline, line);
        // The rider, at the left edge.
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(theme.text);
        canvas.drawCircle(x[0], y[0], Math.max(3, height / 14), dot);
    }
}
