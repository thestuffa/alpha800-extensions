package alphaext.safety;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.RemoteViews;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;

/** The Ride Safety field: a status line, red during an alert. */
final class SafetyField {
    private static final int RED = 0xFFC62828;
    private static final int AMBER = 0xFFF9A825;
    private static final int GREEN = 0xFF2E7D32;

    private SafetyField() {}

    static RemoteViews views(Context context, SafetyExtension.Status status, int width, int height,
            FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.safety_field);
            FieldCanvas f = FieldCanvas.of(Math.max(20, width - 4), Math.max(16, height - 4), pixels);
            draw(f.canvas, f.width, f.height, status, theme);
            views.setImageViewBitmap(R.id.image, f.bitmap);
            return views;
        });
    }

    static void draw(Canvas canvas, int w, int h, SafetyExtension.Status status, FieldTheme theme) {
        boolean alert = status.level == 2;
        int accent = alert ? RED : status.level == 1 ? AMBER : GREEN;
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        float pad = Math.max(3, w * 0.03f);
        if (alert) {
            fill.setColor(RED);
            canvas.drawRoundRect(new RectF(0, 0, w, h), pad, pad, fill);
        } else {
            fill.setColor(accent);
            float dot = Math.min(h * 0.12f, w * 0.04f);
            canvas.drawCircle(pad + dot, h * 0.3f, dot, fill);
        }
        int text = alert ? 0xFFFFFFFF : theme.text;
        int muted = alert ? 0xDDFFFFFF : theme.muted;
        float left = alert ? pad * 2 : pad * 2 + Math.min(h * 0.24f, w * 0.08f);
        float room = w - left - pad;
        Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        big.setFakeBoldText(true);
        big.setColor(text);
        big.setTextSize(Math.min(h * 0.42f, room / (0.58f * Math.max(6, status.title.length()))));
        Paint small = new Paint(Paint.ANTI_ALIAS_FLAG);
        small.setColor(muted);
        small.setTextSize(Math.min(big.getTextSize() * 0.62f, w / (0.55f * Math.max(10, status.line.length()))));
        boolean two = !status.line.isEmpty() && h > big.getTextSize() + small.getTextSize() * 1.6f;
        float total = big.getTextSize() + (two ? small.getTextSize() * 1.3f : 0);
        float y = (h - total) / 2 + big.getTextSize() * 0.85f;
        canvas.drawText(status.title, left, y, big);
        if (two) canvas.drawText(status.line, alert ? left : pad * 2, y + small.getTextSize() * 1.3f, small);
    }
}
