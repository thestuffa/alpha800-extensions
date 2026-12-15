package alphaext.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.xcadey.sdk.XcadeySystem;

import java.util.List;

/**
 * The extensions' settings screens: a title with one line under it, a notice shown only when the rider has to do
 * something, short toggles, item rows with an inline delete, and field previews on a screen of their own.
 */
public final class Ui {
    /** Intent extra: open the activity as its field previews screen. */
    public static final String PREVIEWS = "previews";
    private static final int MUTED = 0xFF757575;
    private static final int WARNING = 0xFFC62828;

    public final Activity activity;
    public final LinearLayout column;
    public final int pad;
    public final int width;
    /** Runs after any toggle changes. */
    public Runnable onChange;

    public Ui(Activity activity) {
        this.activity = activity;
        pad = (int) (12 * activity.getResources().getDisplayMetrics().density);
        width = activity.getResources().getDisplayMetrics().widthPixels - 2 * pad;
        column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(column);
        activity.setContentView(scroll);
    }

    /** True when the activity was opened as its previews screen. */
    public static boolean previews(Activity activity) {
        return activity.getIntent().getBooleanExtra(PREVIEWS, false);
    }

    public void title(String name, String line) {
        TextView title = new TextView(activity);
        title.setText(name);
        title.setTextSize(22);
        column.addView(title);
        if (line != null) {
            TextView sub = text(line, MUTED);
            sub.setPadding(0, pad / 4, 0, 0);
            column.addView(sub);
        }
    }

    private boolean checked;

    /**
     * What the rider has to do in XCADEY, or null: see {@link #problem(Context, HostLink, List)}. Each time the
     * host connects, the switches that need a call are checked once, and {@code again} runs when they answer.
     */
    public String missing(HostLink link, List<Grants.Grant> needed, Runnable again) {
        if (!link.ready()) {
            checked = false;
        } else if (!checked) {
            checked = true;
            Grants.check(activity, link, needed, again);
        }
        return problem(activity, link, needed);
    }

    /** A warning line, hidden while its text is empty: see {@link #show}. */
    public TextView notice() {
        TextView notice = text("", WARNING);
        notice.setPadding(0, pad / 2, 0, 0);
        notice.setVisibility(View.GONE);
        column.addView(notice);
        return notice;
    }

    public static void show(TextView view, String text) {
        view.setText(text == null ? "" : text);
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    public void section(String name) {
        TextView title = text(name, 0xFF00695C);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(0, pad * 2, 0, pad / 4);
        column.addView(title);
    }

    /** A checkbox kept in a boolean preference. */
    public CheckBox toggle(String label, SharedPreferences prefs, String key, boolean fallback) {
        CheckBox box = new CheckBox(activity);
        box.setText(label);
        box.setChecked(prefs.getBoolean(key, fallback));
        box.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean(key, on).apply();
            if (onChange != null) onChange.run();
        });
        column.addView(box);
        return box;
    }

    public Button button(String label, Runnable onClick) {
        Button button = new Button(activity);
        button.setText(label);
        button.setOnClickListener(v -> onClick.run());
        column.addView(button);
        return button;
    }

    /** Opens this activity again as its previews screen. */
    public void previewsButton() {
        button("Field previews", () -> activity.startActivity(new Intent(activity, activity.getClass())
                .putExtra(PREVIEWS, true)));
    }

    public void footer(String text) {
        TextView view = text(text, MUTED);
        view.setTextSize(12);
        view.setPadding(0, pad * 2, 0, 0);
        column.addView(view);
    }

    public TextView text(String text, int color) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(color);
        return view;
    }

    /**
     * A row: an optional checkbox, a title with a muted line under it, and a trash button that asks first.
     * Pass null for what the row doesn't have.
     */
    public LinearLayout item(String title, String line, Boolean checked, CheckBox.OnCheckedChangeListener onToggle,
            String deleteQuestion, Runnable onDelete) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, pad / 4, 0, pad / 4);
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(activity);
        name.setText(title);
        name.setTextSize(16);
        name.setTextColor(0xFF212121);
        texts.addView(name);
        TextView sub = text(line == null ? "" : line, MUTED);
        sub.setVisibility(line == null ? View.GONE : View.VISIBLE);
        texts.addView(sub);
        if (checked != null) {
            CheckBox box = new CheckBox(activity);
            box.setChecked(checked);
            box.setOnCheckedChangeListener(onToggle);
            row.addView(box);
            texts.setOnClickListener(v -> box.toggle());
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (onDelete != null) {
            ImageButton trash = new ImageButton(activity);
            trash.setImageResource(android.R.drawable.ic_menu_delete);
            trash.setBackground(null);
            trash.setContentDescription("Delete " + title);
            trash.setOnClickListener(v -> new AlertDialog.Builder(activity)
                    .setMessage(deleteQuestion)
                    .setPositiveButton("Delete", (d, w) -> onDelete.run())
                    .setNegativeButton("Cancel", null)
                    .show());
            row.addView(trash);
        }
        return row;
    }

    /** The second line of an item row. */
    public static void setLine(LinearLayout item, String line) {
        for (int i = 0; i < item.getChildCount(); i++) {
            View child = item.getChildAt(i);
            if (child instanceof LinearLayout) {
                TextView sub = (TextView) ((LinearLayout) child).getChildAt(1);
                show(sub, line);
                return;
            }
        }
    }

    /**
     * What the rider has to do before the extension works, or null: enable it and turn on its switches, turn on
     * the switches known to be off, or update the app.
     */
    public static String problem(Context context, HostLink link, List<Grants.Grant> needed) {
        XcadeySystem.Status status = link.status();
        if (status == XcadeySystem.Status.INCOMPATIBLE) return "Needs a newer XCADEY app.";
        if (status == XcadeySystem.Status.NOT_ENABLED) {
            return switches("In Extensions → Ride extensions, enable it and turn on:", needed);
        }
        if (status != XcadeySystem.Status.READY) return null;
        List<Grants.Grant> off = Grants.off(context, link, needed);
        return off.isEmpty() ? null : switches("In Extensions → Ride extensions, turn on:", off);
    }

    private static String switches(String intro, List<Grants.Grant> grants) {
        StringBuilder s = new StringBuilder(intro);
        for (Grants.Grant grant : Grants.Grant.values()) {
            if (grants.contains(grant)) s.append("\n• ").append(grant.label);
        }
        return s.toString();
    }
}
