package alphaext.climbs;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The loaded road squares as a graph: pieces meet where they share an end point. Finds the piece the rider is on
 * and guesses the road ahead by going as straight as possible at each junction.
 */
final class Network {
    /** How far from a road the rider can be and still be on it. */
    static final double MATCH_M = 30;
    /** A road whose direction differs this much from the heading isn't the one being ridden. */
    static final double MATCH_DEGREES = 60;
    /** Turns are measured over this much road either side of a junction. */
    static final double TURN_REACH_M = 25;
    /** Going this much straighter on one way than another makes the choice clear. */
    static final double CLEAR_DEGREES = 30;
    /** Changing between road, track and path counts as this much extra turning. */
    static final double CLASS_CHANGE_DEGREES = 15;
    /** Turning back counts as a dead end. */
    static final double U_TURN_DEGREES = 150;
    private static final double CELL_DEGREES = 0.002;

    /** Where the rider is: on a piece, between point {@code segment} and the next, heading forwards or back. */
    static final class Match {
        final int piece;
        final int segment;
        final double t;
        final boolean forward;
        final double meters;

        Match(int piece, int segment, double t, boolean forward, double meters) {
            this.piece = piece;
            this.segment = segment;
            this.t = t;
            this.forward = forward;
            this.meters = meters;
        }
    }

    /** The guessed road ahead, from the rider's position. */
    static final class Path {
        final List<double[]> points = new ArrayList<>(); // {distance, lat, lon, elevation}
        /** Distance to the first junction where the guess could as well have gone another way, or NaN. */
        double unsureFrom = Double.NaN;
        /** True when the path stopped because a square isn't loaded yet. */
        boolean incomplete;

        double length() { return points.isEmpty() ? 0 : points.get(points.size() - 1)[0]; }
    }

    private final List<RoadTile.Piece> pieces = new ArrayList<>();
    /** End point → pieces ending there, as piece index × 2 (+1 when it's the piece's last point). */
    private final Map<Long, List<Integer>> ends = new HashMap<>();
    /** Grid cell → segments in it, as piece index × 65536 + segment. */
    private final Map<Long, List<Long>> cells = new HashMap<>();
    private final Set<Long> squares;

    /** {@code tiles}: square key → its pieces, for every square loaded (also empty ones). */
    Network(Map<Long, List<RoadTile.Piece>> tiles) {
        squares = new HashSet<>(tiles.keySet());
        for (List<RoadTile.Piece> list : tiles.values()) {
            for (RoadTile.Piece piece : list) {
                if (piece.size() < 2) continue;
                int index = pieces.size();
                pieces.add(piece);
                end(piece, 0).add(index * 2);
                end(piece, piece.size() - 1).add(index * 2 + 1);
                for (int s = 0; s + 1 < piece.size(); s++) index(piece, index, s);
            }
        }
    }

    int size() { return pieces.size(); }

    boolean hasSquare(int row, int column) { return squares.contains(RoadTile.key(row, column)); }

    private List<Integer> end(RoadTile.Piece piece, int i) {
        return ends.computeIfAbsent(point(piece, i), k -> new ArrayList<>(3));
    }

    private static long point(RoadTile.Piece piece, int i) {
        return ((long) piece.lat[i] << 32) ^ (piece.lon[i] & 0xFFFFFFFFL);
    }

    private void index(RoadTile.Piece piece, int index, int s) {
        int r0 = cell(Math.min(piece.lat[s], piece.lat[s + 1]));
        int r1 = cell(Math.max(piece.lat[s], piece.lat[s + 1]));
        int c0 = cell(Math.min(piece.lon[s], piece.lon[s + 1]));
        int c1 = cell(Math.max(piece.lon[s], piece.lon[s + 1]));
        for (int r = r0; r <= r1; r++) {
            for (int c = c0; c <= c1; c++) {
                cells.computeIfAbsent(RoadTile.key(r, c), k -> new ArrayList<>()).add((long) index * 65536 + s);
            }
        }
    }

    private static int cell(int units) {
        return (int) Math.floor(units / (CELL_DEGREES * RoadTile.SCALE));
    }

    /** The piece the rider is most likely on, or null when no road nearby runs their way. */
    Match match(double lat, double lon, double heading) {
        double kx = Geo.metersPerDegreeLon(lat);
        int r = cell((int) Math.round(lat * RoadTile.SCALE));
        int c = cell((int) Math.round(lon * RoadTile.SCALE));
        Match best = null;
        double bestScore = Double.MAX_VALUE;
        Set<Long> seen = new HashSet<>();
        for (int dr = -1; dr <= 1; dr++) {
            for (int dc = -1; dc <= 1; dc++) {
                List<Long> list = cells.get(RoadTile.key(r + dr, c + dc));
                if (list == null) continue;
                for (long id : list) {
                    if (!seen.add(id)) continue;
                    int index = (int) (id / 65536), s = (int) (id % 65536);
                    RoadTile.Piece piece = pieces.get(index);
                    double ax = (piece.longitude(s) - lon) * kx, ay = (piece.latitude(s) - lat) * Geo.METERS_PER_DEGREE_LAT;
                    double bx = (piece.longitude(s + 1) - lon) * kx;
                    double by = (piece.latitude(s + 1) - lat) * Geo.METERS_PER_DEGREE_LAT;
                    double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
                    double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / len2));
                    double d = Math.hypot(ax + t * dx, ay + t * dy);
                    if (d > MATCH_M) continue;
                    double along = Math.toDegrees(Math.atan2(dx, dy));
                    double forwardOff = Geo.angle(along, heading);
                    double backOff = Geo.angle(along + 180, heading);
                    boolean forward = forwardOff <= backOff;
                    double off = Math.min(forwardOff, backOff);
                    if (off > MATCH_DEGREES) continue;
                    double score = d + off * 0.5;
                    if (score < bestScore) {
                        bestScore = score;
                        best = new Match(index, s, t, forward, d);
                    }
                }
            }
        }
        return best;
    }

    /** The road ahead of a match, up to {@code meters}, going as straight as possible at junctions. */
    Path ahead(Match match, double meters) {
        Path path = new Path();
        RoadTile.Piece piece = pieces.get(match.piece);
        int s = match.segment;
        double lat = lerp(piece.latitude(s), piece.latitude(s + 1), match.t);
        double lon = lerp(piece.longitude(s), piece.longitude(s + 1), match.t);
        double ele = lerp(piece.ele[s], piece.ele[s + 1], match.t);
        path.points.add(new double[] {0, lat, lon, ele});
        int index = match.piece;
        boolean forward = match.forward;
        int next = forward ? s + 1 : s;
        Set<Integer> visited = new HashSet<>();
        visited.add(index * 2 + (forward ? 0 : 1));
        double distance = 0;
        while (true) {
            piece = pieces.get(index);
            int last = forward ? piece.size() - 1 : 0;
            int step = forward ? 1 : -1;
            for (int i = next; forward ? i <= last : i >= last; i += step) {
                double d = Geo.distance(lat, lon, piece.latitude(i), piece.longitude(i));
                if (d == 0) continue;
                distance += d;
                lat = piece.latitude(i);
                lon = piece.longitude(i);
                path.points.add(new double[] {distance, lat, lon, piece.ele[i]});
                if (distance >= meters) return path;
            }
            // At the piece's end: carry on along the straightest way out.
            List<Integer> out = ends.get(point(piece, last));
            double in = bearingBack(path);
            int chosen = -1;
            double bestScore = Double.MAX_VALUE, secondScore = Double.MAX_VALUE;
            if (out != null) {
                for (int end : out) {
                    int other = end / 2;
                    boolean atLast = (end & 1) == 1;
                    if (other == index && atLast == forward) continue; // where we came in
                    RoadTile.Piece candidate = pieces.get(other);
                    double turn = Geo.angle(in, bearingFrom(candidate, !atLast));
                    if (turn > U_TURN_DEGREES) continue;
                    double score = turn + (candidate.cls != piece.cls ? CLASS_CHANGE_DEGREES : 0);
                    if (score < bestScore) {
                        secondScore = bestScore;
                        bestScore = score;
                        chosen = end;
                    } else if (score < secondScore) {
                        secondScore = score;
                    }
                }
            }
            if (chosen < 0) {
                path.incomplete = onMissingSquare(piece.lat[last], piece.lon[last]);
                return path;
            }
            if (secondScore - bestScore < CLEAR_DEGREES && Double.isNaN(path.unsureFrom)) path.unsureFrom = distance;
            index = chosen / 2;
            forward = (chosen & 1) == 0;
            if (!visited.add(index * 2 + (forward ? 0 : 1))) return path; // going round a loop
            next = forward ? 1 : pieces.get(index).size() - 2;
        }
    }

    /** True when a point on a square border has an unloaded square on the other side. */
    private boolean onMissingSquare(int latUnits, int lonUnits) {
        boolean onRow = Math.floorMod(latUnits, RoadTile.SIZE) == 0;
        boolean onColumn = Math.floorMod(lonUnits, RoadTile.SIZE) == 0;
        if (!onRow && !onColumn) return false;
        int row = Math.floorDiv(latUnits, RoadTile.SIZE), column = Math.floorDiv(lonUnits, RoadTile.SIZE);
        for (int dr = onRow ? -1 : 0; dr <= 0; dr++) {
            for (int dc = onColumn ? -1 : 0; dc <= 0; dc++) {
                if (!hasSquare(row + dr, column + dc)) return true;
            }
        }
        return false;
    }

    /** Bearing of the last {@link #TURN_REACH_M} of the path, pointing forwards. */
    private static double bearingBack(Path path) {
        List<double[]> p = path.points;
        double[] end = p.get(p.size() - 1);
        double[] from = p.get(0);
        for (int i = p.size() - 2; i >= 0; i--) {
            from = p.get(i);
            if (end[0] - from[0] >= TURN_REACH_M) break;
        }
        return Geo.bearing(from[1], from[2], end[1], end[2]);
    }

    /** Bearing of the first {@link #TURN_REACH_M} of a piece leaving from its start (or its end, backwards). */
    private static double bearingFrom(RoadTile.Piece piece, boolean fromStart) {
        int n = piece.size();
        int a = fromStart ? 0 : n - 1;
        int step = fromStart ? 1 : -1;
        int b = a + step;
        while (b + step >= 0 && b + step < n
                && Geo.distance(piece.latitude(a), piece.longitude(a), piece.latitude(b), piece.longitude(b))
                < TURN_REACH_M) {
            b += step;
        }
        return Geo.bearing(piece.latitude(a), piece.longitude(a), piece.latitude(b), piece.longitude(b));
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    List<RoadTile.Piece> pieces() { return Collections.unmodifiableList(pieces); }
}
