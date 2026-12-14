package alphaext.trails;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.widget.RemoteViews;

import com.xcadey.sdk.RiderProfile;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;
import alphaext.common.Units;

/** The Next junction field: how far, then one row per way out with an arrow, a grade badge and the name. */
final class JunctionField {
    private JunctionField() {}

    static RemoteViews views(Context context, Junctions.Junction junction, String message, RiderProfile profile,
            int width, int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.junction_field);
            FieldCanvas f = FieldCanvas.of(Math.max(20, width - 4), Math.max(16, height - 4), pixels);
            draw(f.canvas, f.width, f.height, junction, message, profile, theme);
            views.setImageViewBitmap(R.id.image, f.bitmap);
            return views;
        });
    }

    static void draw(Canvas canvas, int w, int h, Junctions.Junction junction, String message, RiderProfile profile,
            FieldTheme theme) {
        Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
        head.setFakeBoldText(true);
        head.setColor(theme.text);
        if (junction == null) {
            String text = message == null ? "No junction ahead" : message;
            head.setTextSize(Math.min(h * 0.3f, w / (0.58f * Math.max(8, text.length()))));
            head.setColor(theme.muted);
            canvas.drawText(text, 4, h / 2f + head.getTextSize() * 0.35f, head);
            return;
        }
        int rows = Math.min(junction.branches.size(), Math.max(1, (int) ((h - 4) / 24f) - 1));
        float headSize = Math.min(h * 0.24f, Math.max(12, h / (rows + 1.4f) * 0.8f));
        String title = "Junction in " + Units.distance(junction.distanceMeters, profile);
        head.setTextSize(Math.min(headSize, w / (0.58f * title.length())));
        canvas.drawText(title, 4, head.getTextSize() * 0.95f, head);
        float top = head.getTextSize() * 1.25f;
        float row = (h - top) / Math.max(1, rows);
        float side = Math.min(row * 0.9f, w * 0.14f);
        Paint name = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Branches come left to right; show the most useful ones when there isn't room for all.
        java.util.List<Junctions.Branch> shown = new java.util.ArrayList<>(junction.branches);
        if (shown.size() > rows) {
            shown.sort((a, b) -> Integer.compare(score(b), score(a)));
            shown = new java.util.ArrayList<>(shown.subList(0, rows));
            shown.sort((a, b) -> Double.compare(a.turn, b.turn));
        }
        for (int i = 0; i < shown.size(); i++) {
            Junctions.Branch b = shown.get(i);
            float y = top + i * row;
            float cy = y + row / 2f;
            drawArrow(canvas, 4 + side / 2f, cy, side * 0.9f, b.turn, b.noEntry() ? theme.warning : theme.text);
            canvas.save();
            canvas.translate(8 + side, cy - side / 2f);
            TrailField.drawBadge(canvas, Math.round(side), b.trail, theme.dark);
            canvas.restore();
            String text = b.trail.displayName() + (b.noEntry() ? " · no entry" : b.oneWayAlong() ? " · one-way" : "");
            float x = 14 + side * 2;
            name.setColor(b.noEntry() ? theme.warning : b.continuing ? theme.muted : theme.text);
            name.setFakeBoldText(!b.continuing);
            name.setTextSize(Math.max(9, Math.min(side * 0.75f, (w - x - 2) / (0.55f * Math.max(6, text.length())))));
            canvas.drawText(text, x, cy + name.getTextSize() * 0.35f, name);
        }
    }

    private static int score(Junctions.Branch b) {
        return (b.continuing ? 0 : 4) + (b.trail.graded() ? 2 : 0) + (b.trail.name != null ? 1 : 0);
    }

    /** An arrow turned by the branch's angle: up is straight on. */
    static void drawArrow(Canvas canvas, float cx, float cy, float size, double turn, int color) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        float r = size / 2f;
        Path path = new Path();
        path.moveTo(0, -r);
        path.lineTo(r * 0.62f, -r * 0.1f);
        path.lineTo(r * 0.2f, -r * 0.1f);
        path.lineTo(r * 0.2f, r);
        path.lineTo(-r * 0.2f, r);
        path.lineTo(-r * 0.2f, -r * 0.1f);
        path.lineTo(-r * 0.62f, -r * 0.1f);
        path.close();
        canvas.save();
        canvas.translate(cx, cy);
        canvas.rotate((float) turn);
        canvas.drawPath(path, p);
        canvas.restore();
    }
}
