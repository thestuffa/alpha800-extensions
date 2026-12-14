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

}
