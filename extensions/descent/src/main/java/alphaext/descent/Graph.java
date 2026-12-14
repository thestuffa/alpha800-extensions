package alphaext.descent;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.TypedValue;
import android.widget.RemoteViews;

import com.xcadey.sdk.RiderProfile;

import java.util.Locale;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Units;

/** Draws the Next descent field. Shared by the extension service and the preview screen. */
final class Graph {
    private Graph() {}

    static int gradeColor(double grade) {
        if (grade < -2) return 0xFF64B5F6;
        if (grade < 2) return 0xFF66BB6A;
        if (grade < 4) return 0xFFC0CA33;
        if (grade < 6) return 0xFFFDD835;
        if (grade < 8) return 0xFFFB8C00;
        if (grade < 10) return 0xFFE53935;
        return 0xFF8E0000;
    }

    /** An opaque, washed-out version of a grade color for the part already ridden. */
    static int faded(int color, boolean dark) {
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        int grey = dark ? 0x40 : 0xD0;
        return 0xFF000000 | ((r + 2 * grey) / 3) << 16 | ((g + 2 * grey) / 3) << 8 | ((b + 2 * grey) / 3);
    }

    /** A field with a message instead of a graph. */
    static RemoteViews message(Context context, String left, String right, int width, int height,
            FieldTheme theme) {
        RemoteViews views = frame(context, width, height, theme);
        views.setTextViewText(R.id.left, left);
        views.setTextViewText(R.id.right, right);
        return views;
    }

    private static RemoteViews frame(Context context, int width, int height, FieldTheme theme) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.descent_field);
        views.setTextColor(R.id.left, theme.text);
        views.setTextColor(R.id.right, theme.muted);
        int text = Math.max(11, Math.min(height / 5, width / 12));
        views.setTextViewTextSize(R.id.left, TypedValue.COMPLEX_UNIT_PX, text);
        views.setTextViewTextSize(R.id.right, TypedValue.COMPLEX_UNIT_PX, text * 0.85f);
        return views;
    }

    private static int textRow(int width, int height) {
        return Math.max(11, Math.min(height / 5, width / 12)) + 6;
    }

    /** The next descent within 10 km: drop, length, when it starts, steepest grade and tight turns. */
    static RemoteViews descent(Context context, Profile profile, Double progress, RiderProfile rider, int width,
            int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> descent(context, profile, progress, rider, width, height, theme,
                pixels));
    }

    private static RemoteViews descent(Context context, Profile profile, Double progress, RiderProfile rider,
            int width, int height, FieldTheme theme, int pixels) {
        if (profile.elevation == null) {
            return message(context, "No elevation in this route", "", width, height, theme);
        }
        double from = progress == null ? 0 : progress;
        Profile.Descent next = profile.nextDescent(from, 10_000);
        if (next == null) {
            return message(context, "No descent", "in the next " + Units.distance(10_000, rider), width, height,
                    theme);
        }
        RemoteViews views = frame(context, width, height, theme);
        double until = next.start - from;
        views.setTextViewText(R.id.left, "↓ " + Units.elevation(next.drop, rider) + " in "
                + Units.distance(next.end - next.start, rider));
        views.setTextViewText(R.id.right, until > 30 ? "in " + Units.distance(until, rider)
                : String.format(Locale.ROOT, "max %.0f%%", profile.steepestDescent(next.start, next.end)));
        int graphHeight = Math.max(8, height - textRow(width, height) - 6);
        FieldCanvas canvas = FieldCanvas.of(width - 4, graphHeight, pixels);
        draw(canvas, profile, next.start, next.end, until > 30 ? null : from, theme.dark);
        markTurns(canvas, profile.tightTurns(next.start, next.end), next.start, next.end, theme.text);
        views.setImageViewBitmap(R.id.graph, canvas.bitmap);
        return views;
    }

    /** Downhill shades: the steeper, the darker; very steep is purple. Grade is negative going down. */
    static int descentColor(double grade) {
        if (grade > -4) return 0xFF90CAF9;
        if (grade > -8) return 0xFF42A5F5;
        if (grade > -12) return 0xFF1E88E5;
        if (grade > -18) return 0xFF1565C0;
        return 0xFF6A1B9A;
    }

    /** Small triangles in the text color along the top edge where the route turns sharply. */
    private static void markTurns(FieldCanvas target, java.util.List<Double> turns, double from, double to,
            int color) {
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(color);
        float size = Math.max(5f, target.height / 10f);
        for (double d : turns) {
            float x = (float) ((d - from) / (to - from) * target.width);
            Path mark = new Path();
            mark.moveTo(x - size / 2, 0);
            mark.lineTo(x + size / 2, 0);
            mark.lineTo(x, size);
            mark.close();
            target.canvas.drawPath(mark, paint);
        }
    }

    /** Fills the profile between two distances, colored by grade, with an optional position marker. */
    static void draw(FieldCanvas target, Profile profile, double from, double to, Double position,
            boolean dark) {
        Canvas canvas = target.canvas;
        int w = target.width, h = target.height;
        int columns = Math.max(2, Math.min(w, 240));
        double span = to - from;
        double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        double[] e = new double[columns + 1];
        for (int i = 0; i <= columns; i++) {
            e[i] = profile.elevationAt(from + span * i / columns);
            min = Math.min(min, e[i]);
            max = Math.max(max, e[i]);
        }
        // Keep at least 60 m of vertical range so flat routes stay flat.
        double range = Math.max(60, max - min);
        double base = min - range * 0.08;
        double top = base + range * 1.2;
        float columnWidth = w / (float) columns;
        // Color by the grade over a stretch proportional to the view, like a climb profile, not point to point.
        // Planned routes take elevation from terrain models that bump up and down along valley tracks, so
        // shorter windows turn a steady descent into stripes.
        double window = Math.max(span / 20, 150);
        Paint fill = new Paint();
        fill.setStyle(Paint.Style.FILL);
        for (int i = 0; i < columns; i++) {
            double d = from + span * (i + 0.5) / columns;
            float x0 = i * columnWidth, x1 = (i + 1) * columnWidth + 0.5f;
            float y0 = (float) (h - (e[i] - base) / (top - base) * h);
            float y1 = (float) (h - (e[i + 1] - base) / (top - base) * h);
            double grade = profile.grade(d, window);
            int color = grade < -2 ? descentColor(grade) : gradeColor(grade);
            if (position != null && d < position) color = faded(color, dark);
            fill.setColor(color);
            Path column = new Path();
            column.moveTo(x0, h);
            column.lineTo(x0, y0);
            column.lineTo(x1, y1);
            column.lineTo(x1, h);
            column.close();
            canvas.drawPath(column, fill);
        }
        Paint outline = new Paint(Paint.ANTI_ALIAS_FLAG);
        outline.setStyle(Paint.Style.STROKE);
        outline.setStrokeWidth(Math.max(1.5f, h / 60f));
        outline.setColor(dark ? 0xFFBDBDBD : 0xFF424242);
        Path line = new Path();
        for (int i = 0; i <= columns; i++) {
            float x = i * columnWidth;
            float y = (float) (h - (e[i] - base) / (top - base) * h);
            if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
        }
        canvas.drawPath(line, outline);
        if (position != null && position >= from && position <= to) {
            float x = (float) ((position - from) / span * w);
            float y = (float) (h - (profile.elevationAt(position) - base) / (top - base) * h);
            Paint marker = new Paint(Paint.ANTI_ALIAS_FLAG);
            marker.setColor(dark ? 0xFF90CAF9 : 0xFF1565C0);
            marker.setStrokeWidth(Math.max(2f, w / 160f));
            canvas.drawLine(x, 0, x, h, marker);
            canvas.drawCircle(x, y, Math.max(4f, h / 12f), marker);
        }
    }
}
