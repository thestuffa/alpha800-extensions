package alphaext.climbs;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class KeepLastTest {
    @Test
    public void lastResultOutlivesABriefGapOnly() {
        assertFalse("never had a position", ClimbsExtension.keepsLast(-1, 5_000));
        assertTrue("page shown again", ClimbsExtension.keepsLast(100_000, 103_000));
        assertFalse("long gap", ClimbsExtension.keepsLast(100_000, 131_000));
    }
}
