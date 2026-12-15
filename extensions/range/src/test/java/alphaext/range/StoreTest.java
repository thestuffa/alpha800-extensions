package alphaext.range;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.Test;

public class StoreTest {
    @Test
    public void ridesRoundTrip() {
        List<Energy.Ride> rides = Arrays.asList(new Energy.Ride(23_456.4, 812.6, 41.23),
                new Energy.Ride(9_000, 120, 12));
        List<Energy.Ride> back = Store.decode(Store.encode(rides));
        assertEquals(2, back.size());
        assertEquals(23_456, back.get(0).meters, 1e-9);
        assertEquals(813, back.get(0).climbMeters, 1e-9);
        assertEquals(41.2, back.get(0).usedPercent, 1e-9);
    }

    @Test
    public void unreadableRidesAreDropped() {
        assertTrue(Store.decode("not json").isEmpty());
        assertTrue(Store.decode(null).isEmpty());
    }
}
