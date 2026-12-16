package alphaext.safety;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;

public class MessagingTest {
    private static final double G = 9.80665;

    @Test
    public void topicsAreLongRandomAndValid() {
        SecureRandom random = new SecureRandom();
        String a = Ntfy.newTopic(random), b = Ntfy.newTopic(random);
        assertTrue(a.matches("ride-[a-z2-9]{20}"));
        assertFalse(a.equals(b));
        assertTrue(Ntfy.validTopic(a));
        assertFalse(Ntfy.validTopic("short"));
        assertFalse(Ntfy.validTopic("has space in it"));
    }

    @Test
    public void messageJson() throws Exception {
        Ntfy.Message m = new Ntfy.Message("ride-abc12345", "Possible crash", "Line \"one\"\nTwo", Ntfy.URGENT,
                "warning", "https://example.org/t#ride-abc12345");
        JSONObject o = new JSONObject(new String(m.json(), StandardCharsets.UTF_8));
        assertEquals("ride-abc12345", o.getString("topic"));
        assertEquals("Line \"one\"\nTwo", o.getString("message"));
        assertEquals(5, o.getInt("priority"));
        assertEquals("warning", o.getJSONArray("tags").getString(0));
        assertEquals("https://example.org/t#ride-abc12345", o.getString("click"));
    }

    @Test
    public void positionsBatch() throws Exception {
        Ntfy.Message m = Ntfy.positions("ride-abc12345",
                List.of(new Track.Point(1_800_000_000L, 46.512345, 11.854321), new Track.Point(1_800_000_030L, 46.5, 11.9)));
        assertEquals("ride-abc12345-track", m.topic);
        assertEquals(Ntfy.MIN, m.priority);
        JSONObject body = new JSONObject(m.body);
        assertEquals(2, body.getJSONArray("p").length());
        assertEquals(46.51235, body.getJSONArray("p").getJSONArray(0).getDouble(1), 1e-9);
    }

    @Test
    public void trackKeepsAPointEvery30sOr150mAndBatches() {
        Track track = new Track(0);
        double lat = 46.5;
        for (long t = 0; t <= 170_000; t += 5_000) {
            track.add(t, t / 1000, lat, 11.9); // standing still
        }
        assertEquals(6, track.pendingCount());
        assertNull(track.due(170_000, false));
        List<Track.Point> batch = track.due(180_000, false);
        assertEquals(6, batch.size());
        track.sent(180_000, batch);
        assertEquals(0, track.pendingCount());
        // Moving fast: also one per 150 m.
        track.add(181_000, 181, lat + 0.002, 11.9);
        track.add(182_000, 182, lat + 0.004, 11.9);
        assertEquals(2, track.pendingCount());
        assertNull(track.due(200_000, false));
        assertEquals(2, track.due(240_000, true).size());
    }

    @Test
    public void outboxRetriesWithBackoffAndDropsStaleLowPriority() {
        Outbox box = new Outbox();
        Ntfy.Message alert = new Ntfy.Message("t", "a", "b", Ntfy.URGENT, null, null);
        Ntfy.Message info = new Ntfy.Message("t", "i", "b", Ntfy.LOW, null, null);
        box.add(0, alert);
        box.add(0, info);
        assertSame(alert, box.next(0));
        assertNull(box.next(0)); // one at a time
        box.failed(0);
        assertNull(box.next(5_000));
        assertSame(alert, box.next(10_000));
        box.failed(10_000);
        assertNull(box.next(25_000));
        assertSame(alert, box.next(30_000));
        box.sent();
        assertEquals(1, box.size());
        assertNull(box.next(Outbox.STALE_MS + 1)); // the old low-priority one is dropped
        assertEquals(0, box.size());
    }

    @Test
    public void alarmTriggersOnShakeOrTiltNotWhileSettling() {
        MotionAlarm alarm = new MotionAlarm();
        long t = 0;
        assertFalse(alarm.accel(t, 0, G, 0)); // not armed
        alarm.arm(t);
        for (; t < 2_000; t += 20) assertFalse(alarm.accel(t, 3, G + 3, 0)); // pressing the button
        for (; t < 10_000; t += 20) assertFalse(alarm.accel(t, 0, G, 0)); // standing
        boolean shaken = false;
        for (int i = 0; i < 20; i++, t += 20) shaken |= alarm.accel(t, (i % 2 == 0 ? 4 : -4), G, 0);
        assertTrue(shaken);
        // Quiet again, then tilted: not before a minute has passed since the last trigger.
        for (; t < 40_000; t += 20) assertFalse(alarm.accel(t, 0, G, 0));
        boolean tilted = false;
        for (; t < 80_000; t += 20) tilted |= alarm.accel(t, G * 0.5, G * 0.866, 0);
        assertTrue(tilted);
        alarm.disarm();
        assertFalse(alarm.accel(t, 9, 9, 9));
    }
}
