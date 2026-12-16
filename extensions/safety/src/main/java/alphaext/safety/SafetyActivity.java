package alphaext.safety;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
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
        qr = new ImageView(this);
        qr.setAdjustViewBounds(true);
        int size = Math.min(ui.width, 300);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
        params.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        ui.column.addView(qr, params);
        linkText = ui.text("", 0xFF424242);
        linkText.setTextSize(12);
        linkText.setTextIsSelectable(true);
        ui.column.addView(linkText);
        ui.button("Send test message", this::sendTest);
        ui.button("New link", this::askNewLink);
        ui.section("Ride");
        ui.toggle("Crash alerts", Settings.prefs(this), Settings.CRASH, true);
        ui.column.addView(sensitivityRow());
        ui.toggle("Live tracking", Settings.prefs(this), Settings.TRACK, true);
        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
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
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView label = new TextView(this);
        label.setText("Crash sensitivity");
        label.setTextSize(16);
        label.setTextColor(0xFF212121);
        row.addView(label, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, SENSITIVITY);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(Settings.sensitivity(this).ordinal());
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                Settings.setSensitivity(SafetyActivity.this, CrashDetector.Sensitivity.values()[position]);
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        row.addView(spinner);
        return row;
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
