package alphaext.trails;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.util.TypedValue;
import android.widget.RemoteViews;

import com.xcadey.sdk.RiderProfile;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Units;

/** The Trail field: a difficulty badge, the trail's name and a line on difficulty, direction and access. */
final class TrailField {
    private TrailField() {}

    /** A field for a match, or for a message when there is none (loading, no data, no location). */
    static RemoteViews views(Context context, Matcher.Match match, String message, RiderProfile profile, int width,
            int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> views(context, match, message, profile, width, height, theme, pixels));
    }

    private static RemoteViews views(Context context, Matcher.Match match, String message, RiderProfile profile,
            int width, int height, FieldTheme theme, int pixels) {
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.trail_field);
        int side = Math.max(16, Math.min(height - 6, width / 4));
        int column = Math.max(side, height - 4);
        FieldCanvas badge = FieldCanvas.of(side, column, pixels);
        badge.canvas.translate(0, (column - side) / 2f);
        drawBadge(badge.canvas, side, match != null && match.onTrail ? match.trail : null, theme.dark);
        views.setImageViewBitmap(R.id.badge, badge.bitmap);

        String name, detail;
        int detailColor = theme.muted;
        if (match != null && match.onTrail) {
            Trail trail = match.trail;
            name = trail.displayName();
            StringBuilder d = new StringBuilder(trail.difficulty());
            if (trail.noBikes) {
                d.insert(0, "No bikes · ");
                detailColor = theme.warning;
            }
            if (match.wrongWay()) {
                d.insert(0, "WRONG WAY · ");
                detailColor = theme.warning;
            } else if (match.oneWayAlong()) {
                d.append(" · one-way");
            } else if (trail.oneway != 0) {
                d.append(" · one-way trail");
            }
            detail = d.toString();
        } else if (match != null) {
            name = "Off trail";
            detail = "Nearest: " + match.trail.displayName() + " " + match.trail.label() + " · "
                    + Units.distance(match.distanceMeters, profile);
        } else {
            name = "No trail here";
            detail = message;
        }

        // Text gets the rest of the width. Shrink each line so it fits (an average glyph is about 0.55 em).
        int text = Math.max(40, width - side - 14);
        float nameSize = Math.max(11, Math.min(height * 0.34f, text / (0.55f * Math.max(6, name.length()))));
        if (name.length() > 16 && height >= 70) {
            // Two lines are allowed, so a long name can stay bigger.
            nameSize = Math.max(nameSize, Math.min(height * 0.26f, 2 * text / (0.55f * name.length())));
        }
        float detailSize = Math.max(9, Math.min(Math.min(height * 0.2f, nameSize * 0.75f),
                text / (0.55f * Math.max(8, detail.length()))));
        views.setTextViewTextSize(R.id.name, TypedValue.COMPLEX_UNIT_PX, nameSize);
        views.setTextViewTextSize(R.id.detail, TypedValue.COMPLEX_UNIT_PX, detailSize);
        views.setTextViewText(R.id.name, name);
        views.setTextViewText(R.id.detail, detail);
        // Always set both colors: the host reapplies results onto views that may show an earlier warning.
        views.setTextColor(R.id.name, theme.text);
        views.setTextColor(R.id.detail, detailColor);
        return views;
    }

    /**
     * mtb:scale shows as a colored rounded square with "S2"; IMBA-only trails as the IMBA shape (green circle, blue
     * square, black diamond, double black diamond); off trail as an empty outline. On a dark background, black
     * badges get a light outline.
     */
    static void drawBadge(Canvas canvas, int side, Trail trail, boolean dark) {
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        float pad = side * 0.06f;
        RectF box = new RectF(pad, pad, side - pad, side - pad);
        float radius = side * 0.16f;
        if (trail == null) {
            fill.setStyle(Paint.Style.STROKE);
            fill.setStrokeWidth(Math.max(2, side * 0.05f));
            fill.setColor(0xFFBDBDBD);
            canvas.drawRoundRect(box, radius, radius, fill);
            return;
        }
        fill.setColor(trail.color());
        Paint outline = null;
        if (dark && trail.color() == Trail.BLACK) {
            outline = new Paint(Paint.ANTI_ALIAS_FLAG);
            outline.setStyle(Paint.Style.STROKE);
            outline.setStrokeWidth(Math.max(2, side * 0.05f));
            outline.setColor(0xFFE0E0E0);
        }
        if (trail.scale < 0 && trail.imba >= 0 && !trail.noBikes) {
            drawImba(canvas, side, trail.imba, fill);
            if (outline != null) drawImba(canvas, side, trail.imba, outline);
            return;
        }
        canvas.drawRoundRect(box, radius, radius, fill);
        if (outline != null) canvas.drawRoundRect(box, radius, radius, outline);
        Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        label.setColor(0xFFFFFFFF);
        label.setFakeBoldText(true);
        label.setTextAlign(Paint.Align.CENTER);
        String text = trail.scale >= 0 ? "S" + trail.scale : "?";
        label.setTextSize(side * (text.length() > 1 ? 0.44f : 0.52f));
        Paint.FontMetrics m = label.getFontMetrics();
        canvas.drawText(text, side / 2f, side / 2f - (m.ascent + m.descent) / 2, label);
    }

    private static void drawImba(Canvas canvas, int side, int imba, Paint fill) {
        float c = side / 2f;
        float r = side * 0.42f;
        switch (imba) {
            case 0:
            case 1:
                canvas.drawCircle(c, c, r, fill);
                break;
            case 2:
                canvas.drawRect(c - r * 0.85f, c - r * 0.85f, c + r * 0.85f, c + r * 0.85f, fill);
                break;
            case 3:
                canvas.drawPath(diamond(c, c, r), fill);
                break;
            default:
                canvas.drawPath(diamond(c - r * 0.48f, c, r * 0.55f), fill);
                canvas.drawPath(diamond(c + r * 0.48f, c, r * 0.55f), fill);
                break;
        }
    }

    private static Path diamond(float x, float y, float r) {
        Path path = new Path();
        path.moveTo(x, y - r);
        path.lineTo(x + r, y);
        path.lineTo(x, y + r);
        path.lineTo(x - r, y);
        path.close();
        return path;
    }
}
