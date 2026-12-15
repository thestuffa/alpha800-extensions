package alphaext.climbs;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

import alphaext.common.FieldTheme;
import alphaext.common.Grants.Grant;
import alphaext.common.HostLink;
import alphaext.common.PreviewSlot;
import alphaext.common.Ui;

/** Field colours and credits; with {@link Ui#PREVIEWS}, the field, live during a ride or on a made-up road. */
public final class ClimbsActivity extends Activity implements HostLink.Observer {
    private HostLink link;
    private boolean previews;
    private Ui ui;
    private TextView notice;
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
            wide = new PreviewSlot(this, ui.width, 170);
            ui.column.addView(wide.view);
            small = new PreviewSlot(this, ui.width / 2 + 40, 80);
            ui.column.addView(small.view);
            return;
        }
        ui.title("Climbs Ahead", "The next climb on the road ahead, with or without a course.");
        notice = ui.notice();
        ui.section("Fields");
        ui.column.addView(FieldTheme.chooser(this, () -> {}));
        ui.previewsButton();
        ui.footer("Roads © OpenStreetMap contributors (ODbL). Elevation: Copernicus GLO-90, © DLR e.V. 2010–2014 "
                + "and © Airbus Defence and Space GmbH 2014–2018, provided under COPERNICUS by the European Union "
                + "and ESA.");
    }

    @Override
    protected void onStart() {
        super.onStart();
        link = HostLink.acquire(this, ClimbsExtension.SCOPES, false, this);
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

    /** The XCADEY switches Climbs Ahead needs. */
    private List<Grant> needed() {
        List<Grant> needed = new ArrayList<>();
        needed.add(Grant.RIDER_PROFILE);
        needed.add(Grant.LOCATION);
        needed.add(Grant.NAVIGATION);
        needed.add(Grant.NETWORK);
        return needed;
    }

    private void render() {
        if (link == null) return;
        if (!previews) {
            Ui.show(notice, ui.missing(link, needed(), this::render));
            return;
        }
        FieldTheme theme = FieldTheme.current(this, null, null);
        ClimbsExtension.Result now = ClimbsExtension.result;
        Profile profile = now.profile != null ? now.profile : Profile.sample();
        for (PreviewSlot slot : new PreviewSlot[] {wide, small}) {
            slot.setDark(theme.dark);
            slot.show(ClimbField.views(this, profile, null, link.profile(), slot.width, slot.height, theme));
        }
    }
}
