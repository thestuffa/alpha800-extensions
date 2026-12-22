package alphaext.common;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.StateListDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.StyleSpan;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import com.xcadey.sdk.XcadeySystem;

import java.util.List;
import java.util.function.IntConsumer;

/**
 * The extensions' settings screens, in the XCADEY app's own look (its Material 3 colours): the extension's icon
 * and title at the top, one line under them, back in a bar at the bottom, a notice only when the rider has to do
 * something, sections of rows on rounded cards, switches on the right, pill buttons, and field previews on a
 * screen of their own.
 *
 * <p>Rows ({@link #toggle}, {@link #item}, {@link #add}, {@link #previewsButton}) go on the card of the last
 * {@link #section}; buttons, notices, text and anything added to {@link #column} go on the page.
 */
public final class Ui {
    /** Intent extra: open the activity as its field previews screen. */
    public static final String PREVIEWS = "previews";
    private static final String TAG = "AlphaExtUi";

    // XCADEY's colours, sampled from its screens.
    public static final int PRIMARY = 0xFF68548E;
    public static final int TEXT = 0xFF1D1B20;
    public static final int MUTED = 0xFF49454F;
    public static final int ERROR = 0xFFB3261E;
    static final int BACKGROUND = 0xFFFEF7FF;
    static final int OUTLINE = 0xFF79747E;
    static final int DIVIDER = 0xFFF1ECF4;
    public static final int TONAL = 0xFFE8DEF8;
    public static final int ON_TONAL = 0xFF1D192B;
    static final int SWITCH_OFF = 0xFFE6E0E9;
    static final int ERROR_CONTAINER = 0xFFF9DEDC;
    static final int ON_ERROR_CONTAINER = 0xFF410E0B;
    static final int PRESSED = 0x1F68548E;
    /** The header's icon tile. */
    static final int TILE = 0xFFEBDDFF;
    static final int ON_TILE = 0xFF230F46;
    /** XCADEY's bottom bar: see-through, over the end of the page. */
    static final int BOTTOM_BAR = 0xD9DFDFDF;
    private static final int BOTTOM_BAR_DP = 56;

    public final Activity activity;
    /** The page, inside the scroll view between the title and the bottom bar. */
    public final LinearLayout column;
    public final int pad;
    /** The page's width inside its padding, for field previews. */
    public final int width;
    /** Runs after any toggle changes. */
    public Runnable onChange;

    private final TextView barTitle;
    private LinearLayout card;
    private boolean newCard;
    private Button fix;

    public Ui(Activity activity) {
        this.activity = activity;
        pad = dp(activity, 12);
        width = activity.getResources().getDisplayMetrics().widthPixels - 2 * pad;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);

        barTitle = new TextView(activity);
        root.addView(header(), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 62)));

        column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(pad, pad / 2, pad, pad * 2 + dp(activity, BOTTOM_BAR_DP));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(column);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        FrameLayout screen = new FrameLayout(activity);
        screen.addView(root);
        screen.addView(bottomBar(), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                dp(activity, BOTTOM_BAR_DP), Gravity.BOTTOM));
        activity.setContentView(screen);
    }

    /** The extension's icon on a tile with the title beside it, like the headers of XCADEY's screens. */
    private View header() {
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.TOP);
        header.setPadding(dp(activity, 16), dp(activity, 12), pad, 0);
        int size = dp(activity, 42);
        ImageView tile = new ImageView(activity);
        tile.setBackground(rounded(TILE, 12));
        tile.setImageDrawable(glyph());
        header.addView(tile, new LinearLayout.LayoutParams(size, size));
        barTitle.setTextSize(24);
        barTitle.setTypeface(Typeface.DEFAULT_BOLD);
        barTitle.setTextColor(TEXT);
        barTitle.setGravity(Gravity.CENTER_VERTICAL);
        barTitle.setIncludeFontPadding(false);
        barTitle.setSingleLine(true);
        barTitle.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, size, 1);
        lp.leftMargin = dp(activity, 12);
        header.addView(barTitle, lp);
        return header;
    }

    /** The launcher icon's foreground in one colour. */
    private Drawable glyph() {
        Drawable icon = activity.getApplicationInfo().loadIcon(activity.getPackageManager());
        if (!(icon instanceof AdaptiveIconDrawable)) return icon;
        Drawable glyph = ((AdaptiveIconDrawable) icon).getForeground().mutate();
        glyph.setTint(ON_TILE);
        return glyph;
    }

    /** Back at the bottom left, where XCADEY has it on its own screens. */
    private View bottomBar() {
        LinearLayout bar = new LinearLayout(activity);
        bar.setBackgroundColor(BOTTOM_BAR);
        bar.setClickable(true);  // a tap beside the arrow mustn't reach the row behind the bar
        ImageButton back = new ImageButton(activity);
        back.setImageDrawable(backArrow(activity));
        back.setBackground(ripple(null, true));
        back.setContentDescription("Back");
        back.setOnClickListener(v -> activity.finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(activity, 128), ViewGroup.LayoutParams.MATCH_PARENT));
        return bar;
    }

    /** True when the activity was opened as its previews screen. */
    public static boolean previews(Activity activity) {
        return activity.getIntent().getBooleanExtra(PREVIEWS, false);
    }

    /** The title at the top, and a line under it (or null). */
    public void title(String name, String line) {
        barTitle.setText(name);
        activity.setTitle(name);
        if (line != null) {
            TextView sub = text(line, MUTED);
            sub.setPadding(dp(activity, 4), dp(activity, 6), dp(activity, 4), 0);
            page(sub);
        }
    }

    private boolean checked;

    /**
     * What the rider has to do in XCADEY, or null: see {@link #problem(Context, HostLink, List)}. Each time the
     * host connects, the switches that need a call are checked once, and {@code again} runs when they answer.
     * Shows the notice's "Turn on in XCADEY" button while switches are off.
     */
    public String missing(HostLink link, List<Grants.Grant> needed, Runnable again) {
        if (!link.ready()) {
            checked = false;
        } else if (!checked) {
            checked = true;
            Grants.check(activity, link, needed, again);
        }
        String problem = problem(activity, link, needed);
        if (fix != null) {
            boolean switches = problem != null && link.status() != XcadeySystem.Status.INCOMPATIBLE;
            fix.setVisibility(switches ? View.VISIBLE : View.GONE);
        }
        return problem;
    }

    /**
     * A notice for what the rider has to do, hidden while its text is empty: see {@link #show}. Under it, a button
     * opens this extension's switches in XCADEY while {@link #missing} reports some off.
     */
    public TextView notice() {
        TextView notice = text("", ON_ERROR_CONTAINER);
        notice.setBackground(rounded(ERROR_CONTAINER, 16));
        notice.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 12));
        notice.setVisibility(View.GONE);
        LinearLayout.LayoutParams lp = pageParams();
        lp.topMargin = dp(activity, 12);
        closeCard();
        column.addView(notice, lp);
        fix = primary("Turn on in XCADEY", this::openSwitches);
        fix.setVisibility(View.GONE);
        return notice;
    }

    private void openSwitches() {
        try {
            Intent intent = XcadeySystem.createPermissionSettingsIntent(activity);
            if (intent != null) {
                activity.startActivity(intent);
                return;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "No XCADEY permission screen", e);
        }
        if (fix != null) fix.setVisibility(View.GONE);
    }

    /** Sets a notice's text, its first line bold when there are more; hides it while the text is empty. */
    public static void show(TextView view, String text) {
        if (text == null) text = "";
        int nl = text.indexOf('\n');
        if (nl > 0) {
            SpannableString s = new SpannableString(text);
            s.setSpan(new StyleSpan(Typeface.BOLD), 0, nl, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            view.setText(s);
        } else {
            view.setText(text);
        }
        view.setVisibility(TextUtils.isEmpty(text) ? View.GONE : View.VISIBLE);
    }

    /** A section's name; its rows go on a card under it. */
    public void section(String name) {
        closeCard();
        TextView title = text(name, PRIMARY);
        title.setTextSize(14);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(activity, 8), dp(activity, 20), dp(activity, 8), dp(activity, 8));
        page(title);
        newCard = true;
    }

    /** A switch row kept in a boolean preference. */
    public CompoundButton toggle(String label, SharedPreferences prefs, String key, boolean fallback) {
        Switch sw = switchView(activity);
        sw.setChecked(prefs.getBoolean(key, fallback));
        sw.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean(key, on).apply();
            if (onChange != null) onChange.run();
        });
        LinearLayout row = row(activity);
        row.addView(rowText(activity, label, null), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(sw);
        row.setOnClickListener(v -> {
            if (sw.isEnabled()) sw.toggle();
        });
        add(row);
        return sw;
    }

    /** A filled pill button for the screen's main action, on the page. */
    public Button primary(String label, Runnable onClick) {
        return page(pill(activity, label, PRIMARY, 0xFFFFFFFF, onClick));
    }

    /** A pill button, on the page. */
    public Button button(String label, Runnable onClick) {
        return page(pill(activity, label, TONAL, ON_TONAL, onClick));
    }

    /** A "Field previews" row on the current card: opens this activity again as its previews screen. */
    public void previewsButton() {
        add(link(activity, "Field previews", () -> activity.startActivity(new Intent(activity, activity.getClass())
                .putExtra(PREVIEWS, true))));
    }

    public void footer(String text) {
        TextView view = text(text, OUTLINE);
        view.setTextSize(13);
        view.setPadding(dp(activity, 8), dp(activity, 24), dp(activity, 8), 0);
        page(view);
    }

    /** A text view in the screen's body style; not added anywhere. */
    public TextView text(String text, int color) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(15);
        view.setLineSpacing(0, 1.1f);
        return view;
    }

    /** Adds a row to the current card, starting one after a section or anything put on the page. */
    public <V extends View> V add(V row) {
        if (card == null || newCard || column.getChildAt(column.getChildCount() - 1) != card) {
            card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(rounded(0xFFFFFFFF, 16));
            card.setClipToOutline(true);
            column.addView(card, pageParams());
            newCard = false;
        }
        addRow(card, row);
        return row;
    }

    /** Adds a row to a list on a card, with a divider above it unless it's the first. */
    public static <V extends View> V addRow(LinearLayout list, V row) {
        if (list.getChildCount() > 0) {
            View divider = new View(list.getContext());
            divider.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(1, dp(list.getContext(), 1)));
            lp.leftMargin = dp(list.getContext(), 16);
            list.addView(divider, lp);
        }
        list.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    /** Adds a view to the page, after the current card. */
    public <V extends View> V page(V view) {
        closeCard();
        LinearLayout.LayoutParams lp = pageParams();
        if (view instanceof Button) lp.topMargin = dp(activity, 12);
        column.addView(view, lp);
        return view;
    }

    private void closeCard() {
        card = null;
    }

    private LinearLayout.LayoutParams pageParams() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    /**
     * A card row, not added anywhere: a title with a muted line under it, a trash button that asks first, and a
     * switch. Pass null for what the row doesn't have. Put it on the card with {@link #add} or in a list with
     * {@link #addRow}.
     */
    public LinearLayout item(String title, String line, Boolean checked,
            CompoundButton.OnCheckedChangeListener onToggle, String deleteQuestion, Runnable onDelete) {
        LinearLayout row = row(activity);
        row.addView(rowText(activity, title, line), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (onDelete != null) {
            ImageButton trash = new ImageButton(activity);
            trash.setImageResource(android.R.drawable.ic_menu_delete);
            trash.setImageTintList(ColorStateList.valueOf(MUTED));
            trash.setBackground(ripple(null, true));
            trash.setContentDescription("Delete " + title);
            trash.setOnClickListener(v -> new AlertDialog.Builder(activity)
                    .setMessage(deleteQuestion)
                    .setPositiveButton("Delete", (d, w) -> onDelete.run())
                    .setNegativeButton("Cancel", null)
                    .show());
            int touch = dp(activity, 48);
            row.addView(trash, new LinearLayout.LayoutParams(touch, touch));
        }
        if (checked != null) {
            Switch sw = switchView(activity);
            sw.setChecked(checked);
            sw.setOnCheckedChangeListener(onToggle);
            row.addView(sw);
            row.setOnClickListener(v -> {
                if (sw.isEnabled()) sw.toggle();
            });
        }
        return row;
    }

    /** The second line of an item row, or of a {@link #rowText} block. */
    public static void setLine(LinearLayout item, String line) {
        if (item.getChildCount() == 2 && item.getChildAt(1) instanceof TextView) {
            TextView sub = (TextView) item.getChildAt(1);
            sub.setText(line == null ? "" : line);
            sub.setVisibility(TextUtils.isEmpty(line) ? View.GONE : View.VISIBLE);
            return;
        }
        for (int i = 0; i < item.getChildCount(); i++) {
            View child = item.getChildAt(i);
            if (child instanceof LinearLayout) {
                TextView sub = (TextView) ((LinearLayout) child).getChildAt(1);
                sub.setText(line == null ? "" : line);
                sub.setVisibility(TextUtils.isEmpty(line) ? View.GONE : View.VISIBLE);
                return;
            }
        }
    }

    // Building blocks, also for extensions' own rows.

    public static int dp(Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    /** An empty card row: horizontal, at least 60 dp tall, with the card's padding. */
    public static LinearLayout row(Context context) {
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(context, 60));
        row.setPadding(dp(context, 16), dp(context, 8), dp(context, 12), dp(context, 8));
        row.setBackground(ripple(null, false));
        return row;
    }

    /** A row's title, with a muted line under it (hidden while null). */
    public static LinearLayout rowText(Context context, String title, String line) {
        LinearLayout texts = new LinearLayout(context);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(context);
        name.setText(title);
        name.setTextSize(17);
        name.setTextColor(TEXT);
        texts.addView(name);
        TextView sub = new TextView(context);
        sub.setText(line == null ? "" : line);
        sub.setTextSize(14);
        sub.setTextColor(MUTED);
        sub.setPadding(0, dp(context, 2), 0, 0);
        sub.setVisibility(line == null ? View.GONE : View.VISIBLE);
        texts.addView(sub);
        texts.setPadding(0, 0, dp(context, 8), 0);
        return texts;
    }

    /** A row that opens something: its title and a chevron. */
    public static LinearLayout link(Context context, String title, Runnable onClick) {
        LinearLayout row = row(context);
        row.addView(rowText(context, title, null), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageView chevron = new ImageView(context);
        chevron.setImageDrawable(chevron(context, MUTED));
        row.addView(chevron, new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24)));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    /**
     * A row with a choice: its title, the chosen option in the accent colour and a chevron; tapping it lists the
     * options in a dialog and calls {@code onPick} with the one picked.
     */
    public static LinearLayout choice(Context context, String title, String[] options, int selected,
            IntConsumer onPick) {
        LinearLayout row = row(context);
        row.addView(rowText(context, title, null), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView value = new TextView(context);
        value.setText(options[selected]);
        value.setTextSize(16);
        value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        value.setTextColor(PRIMARY);
        row.addView(value);
        ImageView chevron = new ImageView(context);
        chevron.setImageDrawable(chevron(context, MUTED));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(context, 24), dp(context, 24));
        lp.leftMargin = dp(context, 4);
        row.addView(chevron, lp);
        int[] current = {selected};
        row.setOnClickListener(v -> new AlertDialog.Builder(context)
                .setTitle(title)
                .setSingleChoiceItems(options, current[0], (d, which) -> {
                    d.dismiss();
                    if (which == current[0]) return;
                    current[0] = which;
                    value.setText(options[which]);
                    onPick.accept(which);
                })
                .show());
        return row;
    }

    /** A switch in XCADEY's style: a 52 × 32 dp track, a white thumb when on, a small outlined one when off. */
    public static Switch switchView(Context context) {
        Switch sw = new Switch(context);
        sw.setShowText(false);
        sw.setText(null);
        int checked = android.R.attr.state_checked;
        int disabled = -android.R.attr.state_enabled;
        StateListDrawable thumb = new StateListDrawable();
        thumb.addState(new int[] {checked, disabled}, dot(context, 24, BACKGROUND));
        thumb.addState(new int[] {disabled}, dot(context, 16, 0x611D1B20));
        thumb.addState(new int[] {checked}, dot(context, 24, 0xFFFFFFFF));
        thumb.addState(new int[] {}, dot(context, 16, OUTLINE));
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[] {checked, disabled}, track(context, 0x1F1D1B20, 0));
        track.addState(new int[] {disabled}, track(context, 0x0A1D1B20, 0x1F1D1B20));
        track.addState(new int[] {checked}, track(context, PRIMARY, 0));
        track.addState(new int[] {}, track(context, SWITCH_OFF, OUTLINE));
        sw.setThumbDrawable(thumb);
        sw.setTrackDrawable(track);
        sw.setThumbTintList(null);
        sw.setTrackTintList(null);
        sw.setSwitchMinWidth(dp(context, 52));
        sw.setBackground(null);
        return sw;
    }

    /** A full-width pill button, 48 dp tall. */
    public static Button pill(Context context, String label, int fill, int textColor, Runnable onClick) {
        Button button = new Button(context);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(16);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {0x611D1B20, textColor}));
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(context, 24));
        shape.setColor(new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {0x1F1D1B20, fill}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(PRESSED), shape, null));
        button.setStateListAnimator(null);
        button.setMinHeight(dp(context, 48));
        button.setMinimumHeight(dp(context, 48));
        button.setPadding(dp(context, 24), 0, dp(context, 24), 0);
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    static GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radiusDp * android.content.res.Resources.getSystem().getDisplayMetrics().density);
        return shape;
    }

    private static Drawable track(Context context, int fill, int stroke) {
        GradientDrawable track = rounded(fill, 16);
        if (stroke != 0) track.setStroke(dp(context, 2), stroke);
        track.setSize(dp(context, 52), dp(context, 32));
        return track;
    }

    /**
     * A switch thumb: a circle of {@code size} dp centred in 32 dp. Drawn directly, because Switch shifts its
     * track by an InsetDrawable's insets (as optical insets) and the track would be cut off.
     */
    private static Drawable dot(Context context, int size, int color) {
        int box = dp(context, 32);
        float radius = dp(context, size) / 2f;
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                paint.setColor(color);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), radius, paint);
            }

            @Override
            public void setAlpha(int alpha) { paint.setAlpha(alpha); }

            @Override
            public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }

            @Override
            public int getOpacity() { return PixelFormat.TRANSLUCENT; }

            @Override
            public int getIntrinsicWidth() { return box; }

            @Override
            public int getIntrinsicHeight() { return box; }
        };
    }

    private static Drawable ripple(Drawable content, boolean round) {
        Drawable mask = round ? new ShapeDrawable(new android.graphics.drawable.shapes.OvalShape()) : null;
        if (mask == null) mask = new android.graphics.drawable.ColorDrawable(0xFFFFFFFF);
        return new RippleDrawable(ColorStateList.valueOf(PRESSED), content, mask);
    }

    /** XCADEY's back arrow, 28 dp. */
    private static Drawable backArrow(Context context) {
        Path path = new Path();
        path.moveTo(20, 11);
        path.lineTo(7.83f, 11);
        path.lineTo(13.42f, 5.41f);
        path.lineTo(12, 4);
        path.lineTo(4, 12);
        path.lineTo(12, 20);
        path.lineTo(13.41f, 18.59f);
        path.lineTo(7.83f, 13);
        path.lineTo(20, 13);
        path.close();
        ShapeDrawable icon = new ShapeDrawable(new PathShape(path, 24, 24));
        icon.getPaint().setColor(TEXT);
        icon.getPaint().setAntiAlias(true);
        int size = dp(context, 28);
        icon.setIntrinsicWidth(size);
        icon.setIntrinsicHeight(size);
        return icon;
    }

    /** A chevron icon pointing right, 24 dp. */
    public static Drawable chevron(Context context, int color) {
        Path path = new Path();
        path.moveTo(9, 6);
        path.lineTo(15, 12);
        path.lineTo(9, 18);
        ShapeDrawable icon = new ShapeDrawable(new PathShape(path, 24, 24));
        Paint paint = icon.getPaint();
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.2f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setAntiAlias(true);
        int size = dp(context, 24);
        icon.setIntrinsicWidth(size);
        icon.setIntrinsicHeight(size);
        return icon;
    }

    /**
     * What the rider has to do before the extension works, or null: enable it and turn on its switches, turn on
     * the switches known to be off, or update the app.
     */
    public static String problem(Context context, HostLink link, List<Grants.Grant> needed) {
        XcadeySystem.Status status = link.status();
        if (status == XcadeySystem.Status.INCOMPATIBLE) return "Needs a newer XCADEY app.";
        if (status == XcadeySystem.Status.NOT_ENABLED) {
            return switches("Enable it in Extensions → Ride extensions, and turn on:", needed);
        }
        if (status != XcadeySystem.Status.READY) return null;
        List<Grants.Grant> off = Grants.off(context, link, needed);
        return off.isEmpty() ? null : switches("Turn on in Extensions → Ride extensions:", off);
    }

    private static String switches(String intro, List<Grants.Grant> grants) {
        StringBuilder s = new StringBuilder(intro);
        for (Grants.Grant grant : Grants.Grant.values()) {
            if (grants.contains(grant)) s.append("\n• ").append(grant.label);
        }
        return s.toString();
    }
}
