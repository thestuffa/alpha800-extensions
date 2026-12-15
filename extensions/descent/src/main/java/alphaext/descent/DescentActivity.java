package alphaext.descent;

import android.app.Activity;
import android.os.Bundle;
import android.widget.SeekBar;
import android.widget.TextView;

import com.xcadey.sdk.RideRoute;

import alphaext.common.FieldTheme;
import alphaext.common.HostLink;
import alphaext.common.Grants;
import alphaext.common.Grants.Grant;

import java.util.ArrayList;
import java.util.List;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;

/** Field colours; opened with {@link Ui#PREVIEWS}, a preview along the selected course or a sample route. */
public final class DescentActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
    private TextView source;
    private SeekBar position;
    private PreviewSlot descentSlot;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ui = new Ui(this);
        ui.onChange = this::render;
        previews = Ui.previews(this);
        if (previews) {
            ui.title("Field previews", null);
            source = ui.text("", 0xFF757575);
            ui.column.addView(source);
            ui.section("Position along the route");
            position = new SeekBar(this);
            position.setMax(1000);
            position.setProgress(380);
            position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) { render(); }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            ui.column.addView(position);
            descentSlot = new PreviewSlot(this, ui.width, 170);
            ui.column.addView(descentSlot.view);
            return;
        }
        ui.title("Next Descent", "The next downhill on your course: drop, length, steepest grade and turns.");
        notice = ui.notice();
        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, DescentExtension.SCOPES, false, this);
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

    /** The XCADEY switches Next Descent needs. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.LOCATION);
        needed.add(Grant.NAVIGATION);
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (!previews) {
            Ui.show(notice, ui.missing(link, needed(), this::render));
            return;
        }
        RideRoute route = link.route();
        Profile profile = DescentExtension.profile(route);
        source.setText(profile == null ? "Sample route" : route.name());
        if (profile == null) profile = Profile.sample();
        double at = profile.total * position.getProgress() / 1000.0;
        FieldTheme theme = FieldTheme.current(this, null, null);
        descentSlot.setDark(theme.dark);
        descentSlot.show(Graph.descent(this, profile, at, link.profile(), descentSlot.width, descentSlot.height,
                theme));
    }
}
