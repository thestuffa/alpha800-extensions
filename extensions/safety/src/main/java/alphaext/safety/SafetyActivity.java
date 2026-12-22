package alphaext.safety;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.xcadey.sdk.OperationResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import alphaext.common.FieldTheme;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;
import io.nayuki.qrcodegen.QrCode;

/** The contact link, crash alerts and live tracking; with {@link Ui#PREVIEWS}, the field. */
public final class SafetyActivity extends Activity implements HostLink.Observer {
    private static final String[] SENSITIVITY = {"Low", "Medium", "High"};

    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private ImageView qr;
    private TextView linkText;
    private PreviewSlot wide;
    private PreviewSlot small;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        ui.onChange = this::render;
        previews = Ui.previews(this);
        if (previews) {
            ui.title("Field previews", null);
            wide = new PreviewSlot(this, ui.width, 90);
            ui.column.addView(wide.view);
            small = new PreviewSlot(this, ui.width / 2 + 40, 80);
            ui.column.addView(small.view);
            return;
        }
        ui.title("Ride Safety", "Crash alerts and live tracking for someone you trust.");
        notice = ui.notice();
        ui.section("Contact");
        LinearLayout contact = new LinearLayout(this);
        contact.setOrientation(LinearLayout.VERTICAL);
        contact.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        contact.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 12));
        qr = new ImageView(this);
        qr.setAdjustViewBounds(true);
        int size = Math.min(ui.width - Ui.dp(this, 32), Ui.dp(this, 200));
        contact.addView(qr, new LinearLayout.LayoutParams(size, size));
        linkText = ui.text("", Ui.MUTED);
        linkText.setTextSize(13);
        linkText.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        linkText.setTextIsSelectable(true);
        linkText.setPadding(0, Ui.dp(this, 8), 0, 0);
        contact.addView(linkText);
        ui.add(contact);
        ui.add(Ui.link(this, "New link", this::askNewLink));
        ui.button("Send test message", this::sendTest);
        ui.section("Ride");
        ui.toggle("Crash alerts", Settings.prefs(this), Settings.CRASH, true);
        ui.add(sensitivityRow());
        ui.toggle("Live tracking", Settings.prefs(this), Settings.TRACK, true);
        ui.section("Fields");
        ui.add(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
        ui.footer("Messages go through ntfy.sh: anyone with the link can read them. Shortcuts: I'm OK, Bike alarm.");
        showLink();
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, SafetyExtension.SCOPES, true, this);
        render();
    }

    @Override
    protected void onStop() {
        link.release(this);
        link = null;
        super.onStop();
    }

    @Override
    public void onHostChanged(HostLink link) {
        render();
    }

    private void showLink() {
        String url = Settings.link(Settings.topic(this));
        linkText.setText(url);
        qr.setImageBitmap(qrBitmap(url));
    }

    static Bitmap qrBitmap(String text) {
        QrCode code = QrCode.encodeText(text, QrCode.Ecc.MEDIUM);
        int border = 2, scale = 6, side = (code.size + border * 2) * scale;
        int[] pixels = new int[side * side];
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                int mx = x / scale - border, my = y / scale - border;
                boolean dark = mx >= 0 && my >= 0 && mx < code.size && my < code.size && code.getModule(mx, my);
                pixels[y * side + x] = dark ? Color.BLACK : Color.WHITE;
            }
        }
        return Bitmap.createBitmap(pixels, side, side, Bitmap.Config.RGB_565);
    }

    private void askNewLink() {
        new AlertDialog.Builder(this)
                .setMessage("Whoever has the current link stops getting your messages.")
                .setPositiveButton("New link", (d, w) -> {
                    Settings.newTopic(this);
                    showLink();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void sendTest() {
        if (link == null || !link.ready()) {
            Toast.makeText(this, "XCADEY isn't connected", Toast.LENGTH_SHORT).show();
            return;
        }
        // The answer takes a few seconds through XCADEY, so say something at once.
        Toast sending = Toast.makeText(this, "Sending…", Toast.LENGTH_LONG);
        sending.show();
        String topic = Settings.topic(this);
        Ntfy.Message message = new Ntfy.Message(topic, "Test from Ride Safety",
                "This is where crash alerts will arrive.", Ntfy.HIGH, "wave", Settings.link(topic));
        link.system().makeHttpRequest("POST", Ntfy.SERVER, Collections.singletonMap("Content-Type",
                "application/json"), message.json(), true, result -> {
                    Grants.result(this, Grant.NETWORK, result);
                    int code = result.status() == OperationResult.Status.OK ? result.httpStatusCode() : 0;
                    String text = code >= 200 && code < 300 ? "Sent"
                            : result.status() == OperationResult.Status.OK ? "Not sent: HTTP " + code
                            : "Not sent: " + result.status().name().toLowerCase(java.util.Locale.ROOT)
                                    .replace('_', ' ');
                    sending.cancel();
                    Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
                    render();
                });
    }

    private LinearLayout sensitivityRow() {
        return Ui.choice(this, "Crash sensitivity", SENSITIVITY, Settings.sensitivity(this).ordinal(),
                which -> Settings.setSensitivity(this, CrashDetector.Sensitivity.values()[which]));
    }

    /** The XCADEY switches Ride Safety needs. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.LIVE_METRICS);
        needed.add(Grant.FIT);
        needed.add(Grant.LOCATION);
        needed.add(Grant.NETWORK);
        needed.add(Grant.ALERTS);
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (!previews) {
            String missing = ui.missing(link, needed(), this::render);
            if (missing == null && Settings.soundOff(this)) {
                missing = "Crash alerts can't beep: turn on Settings → System → Sound.";
            }
            Ui.show(notice, missing);
            return;
        }
        FieldTheme theme = FieldTheme.current(this, null, null);
        SafetyExtension.Status now = SafetyExtension.status;
        SafetyExtension.Status[] shown = link.riding() ? new SafetyExtension.Status[] {now, now}
                : new SafetyExtension.Status[] {new SafetyExtension.Status("Live tracking", "Sent 2 min ago", 0),
                        new SafetyExtension.Status("Alert in 42 s", "Ride on or press I'm OK", 2)};
        PreviewSlot[] slots = {wide, small};
        for (int i = 0; i < slots.length; i++) {
            slots[i].setDark(theme.dark);
            slots[i].show(SafetyField.views(this, shown[i], slots[i].width, slots[i].height, theme));
        }
    }
}
