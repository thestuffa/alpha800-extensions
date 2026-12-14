package alphaext.trails;

/** Made-up trails for the previews in the data page editor and on the settings screen. */
final class Samples {
    private Samples() {}

    private static Trail trail(String name, int scale, int imba, int oneway) {
        return new Trail("sample", 1, name, scale, imba, oneway, false, "path", new double[] {44.180, 44.181},
                new double[] {8.340, 8.341});
    }

    static Matcher.Match onTrail() {
        return new Matcher.Match(trail("Rollercoaster", 2, -1, 1), 4, true, 1);
    }

    static Matcher.Match wrongWay() {
        return new Matcher.Match(trail("Rollercoaster", 2, -1, 1), 4, true, -1);
    }

    static Matcher.Match imba() {
        return new Matcher.Match(trail("Lower Whoop-de-doos", -1, 2, 0), 3, true, 1);
    }

    static Matcher.Match offTrail() {
        return new Matcher.Match(trail("Ridge Line", 3, -1, 0), 140, false, 0);
    }


    /** A three-way junction 60 m ahead. */
    static Junctions.Junction junction() {
        java.util.List<Junctions.Branch> branches = java.util.Arrays.asList(
                new Junctions.Branch(trail("Ridge Line", 3, -1, 0), -55, 1, false),
                new Junctions.Branch(trail("Rollercoaster", 2, -1, 0), 5, 1, true),
                new Junctions.Branch(trail("Fire road", -1, -1, 1), 95, -1, false));
        return new Junctions.Junction(60, 44.18, 8.34, branches);
    }
}
