package alphaext.service;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.widget.RemoteViews;

import alphaext.common.FieldCanvas;
import alphaext.common.FieldTheme;

/** The Next service field: the most worn item on the bike, what is left and a bar. */
final class ServiceField {
    static final int OK_COLOR = 0xFF43A047;
    static final int SOON_COLOR = 0xFFFFA000;

    private ServiceField() {}

    /** A sample for the field editor and the settings preview. */
    static Ledger.Status sample() {
        Ledger.Bike bike = new Ledger.Bike("sample");
        bike.name = "Trailbike";
        Ledger.Item item = new Ledger.Item(Ledger.kind("fork-lowers"), true, 50, 0);
        return new Ledger.Status(bike, item, 42);
    }

    static RemoteViews views(Context context, Ledger.Status status, String message, boolean imperial, int width,
            int height, FieldTheme theme) {
        return FieldCanvas.fitted(pixels -> {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.service_field);
            FieldCanvas f = FieldCanvas.of(Math.max(20, width - 4), Math.max(16, height - 4), pixels);
            draw(f.canvas, f.width, f.height, status, message, imperial, theme);
            views.setImageViewBitmap(R.id.image, f.bitmap);
            return views;
        });
    }

    static int color(Ledger.Status status, FieldTheme theme) {
        if (status.due()) return theme.warning;
        return status.soon() ? SOON_COLOR : OK_COLOR;
    }

    static void draw(Canvas canvas, int w, int h, Ledger.Status status, String message, boolean imperial,
            FieldTheme theme) {
        Paint name = new Paint(Paint.ANTI_ALIAS_FLAG);
        name.setColor(theme.muted);
        if (status == null) {
            name.setTextAlign(Paint.Align.CENTER);
            name.setTextSize(Math.min(h * 0.3f, w / (0.55f * Math.max(8, message.length()))));
            canvas.drawText(message, w / 2f, h / 2f + name.getTextSize() * 0.35f, name);
            return;
        }
        boolean bar = h >= 60;
        float textBottom = bar ? h * 0.78f : h;
        String title = status.item.kind.name;
        String left = status.left(imperial);
        name.setTextSize(Math.min(textBottom * 0.32f, w / (0.55f * Math.max(8, title.length()))));
        Paint big = new Paint(Paint.ANTI_ALIAS_FLAG);
        big.setFakeBoldText(true);
        big.setColor(status.due() ? theme.warning : theme.text);
        big.setTextSize(Math.min(textBottom * 0.5f, w / (0.6f * Math.max(6, left.length()))));
        float gap = (textBottom - name.getTextSize() - big.getTextSize()) / 3;
        float pad = w * 0.04f;
        canvas.drawText(title, pad, gap + name.getTextSize() * 0.85f, name);
        canvas.drawText(left, pad, 2 * gap + name.getTextSize() + big.getTextSize() * 0.85f, big);
        if (!bar) return;
        float barTop = h * 0.82f, barHeight = Math.max(4, h * 0.1f);
        Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        track.setColor(theme.dark ? 0xFF3A3A3A : 0xFFE0E0E0);
        RectF r = new RectF(pad, barTop, w - pad, barTop + barHeight);
        canvas.drawRoundRect(r, barHeight / 2, barHeight / 2, track);
        Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        fill.setColor(color(status, theme));
        float f = (float) Math.max(0.03, Math.min(1, status.fraction()));
        canvas.drawRoundRect(new RectF(pad, barTop, pad + (w - 2 * pad) * f, barTop + barHeight),
                barHeight / 2, barHeight / 2, fill);
    }
}
