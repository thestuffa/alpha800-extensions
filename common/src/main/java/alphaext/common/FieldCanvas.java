package alphaext.common;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Parcel;
import android.widget.RemoteViews;

import com.xcadey.sdk.FieldViewConfig;

import java.util.function.IntFunction;

/**
 * A bitmap for one graphical field. Draw in slot pixels: the canvas is already scaled when the bitmap is smaller
 * than the slot.
 *
 * <p>The host refuses field results over 64 KiB as measured in a Parcel. Android moves bitmaps over 16 KiB into
 * shared memory, outside that measure, so full-size graphs normally fit. {@link #fitted} still measures each
 * result and redraws at about 48 KiB of pixels when it would not.
 */
public final class FieldCanvas {
    /** Full resolution, capped at about 1 MiB of pixels. */
    public static final int FULL = 260_000;
    /** About 48 KiB of ARGB pixels, which fits even when the bitmap is copied into the Parcel. */
    public static final int SMALL = 12_000;
    private static final int MAX_FIELD_BYTES = 60_000;

    public final int width;
    public final int height;
    public final Bitmap bitmap;
    public final Canvas canvas;

    private FieldCanvas(int width, int height, int maxPixels) {
        this.width = width;
        this.height = height;
        double scale = Math.min(1, Math.sqrt(maxPixels / (double) (width * height)));
        int w = Math.max(1, (int) Math.floor(width * scale));
        int h = Math.max(1, (int) Math.floor(height * scale));
        bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        canvas = new Canvas(bitmap);
        canvas.scale(w / (float) width, h / (float) height);
    }

    public static FieldCanvas of(int width, int height, int maxPixels) {
        return new FieldCanvas(Math.max(1, width), Math.max(1, height), maxPixels);
    }

    /** Builds the views at full resolution, or again with small bitmaps if the result would be refused. */
    public static RemoteViews fitted(IntFunction<RemoteViews> build) {
        RemoteViews full = build.apply(FULL);
        return size(full) <= MAX_FIELD_BYTES ? full : build.apply(SMALL);
    }

    private static int size(RemoteViews views) {
        Parcel parcel = Parcel.obtain();
        try {
            views.writeToParcel(parcel, 0);
            return parcel.dataSize();
        } finally {
            parcel.recycle();
        }
    }

    /** Pixel width of the slot, or a representative size for editors that report none. */
    public static int width(FieldViewConfig config) {
        int w = config == null ? 0 : config.widthPx();
        return w > 0 ? w : 240;
    }

    public static int height(FieldViewConfig config) {
        int h = config == null ? 0 : config.heightPx();
        return h > 0 ? h : 120;
    }
}
