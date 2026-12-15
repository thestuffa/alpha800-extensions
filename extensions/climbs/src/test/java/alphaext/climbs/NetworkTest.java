package alphaext.climbs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/** A made-up network in the square at 40.00°N 2.00°E (rows of 1e-5°: about 1.1 m north, 0.85 m east). */
public class NetworkTest {
    static RoadTile.Piece piece(int cls, int[]... points) {
        int[] lat = new int[points.length], lon = new int[points.length], ele = new int[points.length];
        for (int i = 0; i < points.length; i++) {
            lat[i] = points[i][0];
            lon[i] = points[i][1];
            ele[i] = points[i].length > 2 ? points[i][2] : 100;
        }
        return new RoadTile.Piece(cls, lat, lon, ele);
    }

    static Network network(RoadTile.Piece... pieces) {
        Map<Long, List<RoadTile.Piece>> tiles = new HashMap<>();
        tiles.put(RoadTile.key(2000, 100), new ArrayList<>(Arrays.asList(pieces)));
        return new Network(tiles);
    }

    private static final int[] J = {4_000_500, 201_000};

    @Test
    public void goesStraightAtAJunction() {
        Network net = network(
                piece(1, new int[] {4_000_500, 200_100}, J),
                piece(1, J, new int[] {4_000_520, 201_900}),
                piece(1, J, new int[] {4_001_500, 201_000}));
        Network.Match match = net.match(40.005, 2.005, 90);
        assertNotNull(match);
        assertTrue(match.forward);
        Network.Path path = net.ahead(match, 5_000);
        double[] end = path.points.get(path.points.size() - 1);
        assertEquals(2.019, end[2], 1e-9);
        assertTrue(Double.isNaN(path.unsureFrom));
    }

    @Test
    public void marksAForkAsUnsure() {
        Network net = network(
                piece(1, new int[] {4_000_500, 200_100}, J),
                piece(1, J, new int[] {4_000_700, 201_900}),
                piece(1, J, new int[] {4_000_300, 201_900}));
        Network.Path path = net.ahead(net.match(40.005, 2.005, 90), 5_000);
        assertEquals(Geo.distance(40.005, 2.005, 40.005, 2.01), path.unsureFrom, 1);
    }

    @Test
    public void prefersTheSameKindOfWay() {
        // A track forks off 10° straighter than the road's own bend: the road wins by the class-change cost.
        Network net = network(
                piece(1, new int[] {4_000_500, 200_100}, J),
                piece(1, J, new int[] {4_000_700, 201_900}),
                piece(2, J, new int[] {4_000_570, 201_900}));
        Network.Path path = net.ahead(net.match(40.005, 2.005, 90), 5_000);
        assertEquals(40.007, path.points.get(path.points.size() - 1)[1], 1e-9);
    }

    @Test
    public void followsTheHeadingBackwards() {
        Network net = network(piece(1, new int[] {4_000_500, 200_100}, J));
        Network.Match match = net.match(40.005, 2.005, 270);
        assertFalse(match.forward);
        Network.Path path = net.ahead(match, 5_000);
        assertEquals(2.001, path.points.get(path.points.size() - 1)[2], 1e-9);
        assertFalse(path.incomplete);
    }

    @Test
    public void noMatchAcrossTheRoad() {
        Network net = network(piece(1, new int[] {4_000_500, 200_100}, J));
        assertNull(net.match(40.005, 2.005, 0)); // heading north across an east-west road
        assertNull(net.match(40.0056, 2.005, 90)); // 67 m away
    }

    @Test
    public void stopsAtAnUnloadedSquare() {
        Network net = network(piece(1, new int[] {4_000_500, 200_100}, new int[] {4_000_500, 202_000}));
        Network.Path path = net.ahead(net.match(40.005, 2.005, 90), 5_000);
        assertTrue(path.incomplete);
    }

    @Test
    public void stopsAtTheRequestedDistance() {
        Network net = network(piece(1, new int[] {4_000_500, 200_100}, new int[] {4_000_500, 200_600},
                new int[] {4_000_500, 201_100}, new int[] {4_000_500, 201_600}));
        Network.Path path = net.ahead(net.match(40.005, 2.002, 90), 500);
        assertTrue(path.length() >= 500);
        assertTrue(path.length() < 1_000);
    }

    @Test
    public void carriesElevationAlong() {
        Network net = network(piece(2, new int[] {4_000_500, 200_100, 300}, new int[] {4_000_500, 201_100, 400}));
        Network.Path path = net.ahead(net.match(40.005, 2.006, 90), 5_000);
        assertEquals(350, path.points.get(0)[3], 1e-6);
        assertEquals(400, path.points.get(path.points.size() - 1)[3], 1e-9);
    }
}
