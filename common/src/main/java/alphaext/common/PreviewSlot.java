package alphaext.common;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RemoteViews;

/** A box of a ride-page slot's pixel size that shows a field's RemoteViews, for the extensions' preview screens. */
public final class PreviewSlot {
    public final int width;
    public final int height;
    public final FrameLayout view;

    public PreviewSlot(Context context, int width, int height) {
        this.width = width;
        this.height = height;
        view = new FrameLayout(context);
        GradientDrawable border = new GradientDrawable();
        border.setStroke(1, 0xFFBBBBBB);
        view.setBackground(border);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = 8;
        view.setLayoutParams(params);
    }

    public void show(RemoteViews views) {
        view.removeAllViews();
        if (views == null) return;
        View applied = views.apply(view.getContext(), view);
        view.addView(applied, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
    }
}
