package alphaext.headwind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONObject;
import org.junit.Test;

public class RainTest {
    private static final long T0 = 1_797_283_800L;

    private static Rain rain(double... mmPer15) {
        long[] times = new long[mmPer15.length];
        for (int i = 0; i < times.length; i++) times[i] = T0 + (long) i * Rain.SLOT_S;
        return new Rain(times, mmPer15, new long[] {T0, T0 + 3600}, new int[] {20, 80});
    }

    private static long at(int minutes) { return (T0 + minutes * 60L) * 1000; }

    @Test
    public void dryForTheWholeForecast() {
        Rain.Outlook o = rain(0, 0, 0, 0, 0, 0, 0, 0).outlook(at(5));
        assertEquals(Rain.Kind.DRY, o.kind);
        assertEquals(115, o.horizonMinutes);
        assertEquals("Dry for 1 h 55", o.headline());
    }

    @Test
    public void drizzleBelowTheThresholdCountsAsDry() {
        assertEquals(Rain.Kind.DRY, rain(0, 0.05, 0.05, 0).outlook(at(0)).kind);
    }

    @Test
    public void rainLaterGivesMinutesPeakAndChance() {
        Rain.Outlook o = rain(0, 0, 0, 0, 0.2, 0.5, 0.1, 0).outlook(at(10));
        assertEquals(Rain.Kind.LATER, o.kind);
        assertEquals(50, o.minutes);
        assertEquals(2.0, o.peakMmPerHour, 1e-9);
        assertEquals(80, o.chance);
        assertEquals("Rain in 50 min", o.headline());
        assertEquals("light, 2.0 mm/h · 80%", o.detail());
        assertEquals("light · 80%", o.alertDetail());
        assertEquals("\uD83C\uDF27\uFE0F " + Rain.duration(o.minutes), o.alertTitle());
    }

    @Test
    public void rainingNowSaysWhenItStops() {
        Rain.Outlook o = rain(0.5, 2.0, 0.1, 0, 0).outlook(at(5));
        assertEquals(Rain.Kind.RAINING, o.kind);
        assertEquals(40, o.minutes);
        assertEquals("stops in 40 min · 8.0 mm/h", o.detail());
        assertEquals("heavy", Rain.intensity(o.peakMmPerHour));
    }

    @Test
    public void outsideTheForecastThereIsNone() {
        Rain r = rain(0, 0);
        assertEquals(Rain.Kind.NONE, r.outlook(at(-1)).kind);
        assertEquals(Rain.Kind.NONE, r.outlook(at(30)).kind);
    }

    @Test
    public void parsesOpenMeteoAndRoundTrips() throws Exception {
        String body = "{\"minutely_15\":{\"time\":[" + T0 + "," + (T0 + 900) + "],\"precipitation\":[0.0,0.4]},"
                + "\"hourly\":{\"time\":[" + T0 + "],\"precipitation_probability\":[65]}}";
        Rain r = Rain.parse(new JSONObject(body));
        Rain again = Rain.parse(new JSONObject(r.toJson()));
        Rain.Outlook o = again.outlook(at(1));
        assertEquals(Rain.Kind.LATER, o.kind);
        assertEquals(14, o.minutes);
        assertEquals(65, o.chance);
    }

    @Test
    public void alertsOnceUntilItHasBeenDry() {
        Rain.Alerter alerter = new Rain.Alerter();
        Rain r = rain(0, 0, 0, 0, 0, 0, 0.5, 0.5, 0, 0, 0, 0, 0, 0, 0, 0);
        assertNull(alerter.update(r.outlook(at(0))));      // rain in 90 min: too early
        assertNotNull(alerter.update(r.outlook(at(65))));  // in 25 min: warn
        assertNull(alerter.update(r.outlook(at(80))));     // in 10 min: already warned
        assertNull(alerter.update(r.outlook(at(95))));     // raining: already warned
        assertNull(alerter.update(r.outlook(at(125))));    // dry again: re-armed
        Rain later = rain(0, 0.5, 0.5);
        assertNotNull(alerter.update(later.outlook(at(0))));
    }

    @Test
    public void durations() {
        assertEquals("45 min", Rain.duration(45));
        assertEquals("1 h", Rain.duration(62));
        assertEquals("1 h 30", Rain.duration(90));
        assertEquals("5 h", Rain.duration(330));
    }
}
