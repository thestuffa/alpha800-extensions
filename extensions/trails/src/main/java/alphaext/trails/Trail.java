package alphaext.trails;

/**
 * One OpenStreetMap way that a mountain biker might ride, or the part of it inside one tile, with its MTB difficulty
 * and one-way rules. The tags were already read by the tile builder.
 */
final class Trail {
    static final int GREEN = 0xFF2E7D32;
    static final int BLUE = 0xFF1565C0;
    static final int RED = 0xFFD32F2F;
    static final int BLACK = 0xFF212121;
    static final int PURPLE = 0xFF6A1B9A;
    static final int GRAY = 0xFF8A8A8A;

    /** Unique per tile piece: a way crossing tiles is one Trail per tile, all with the same id. */
    final String key;
    /** The OSM way id. */
    final long id;
    /** mtb:name, else name, else ref; null when the way has none. */
    final String name;
    /** mtb:scale 0–6, or -1 when not tagged. */
    final int scale;
    /** mtb:scale:imba 0–4, or -1 when not tagged. */
    final int imba;
    /** 1 when only riding in the way's drawing direction is allowed, -1 only against it, 0 both ways. */
    final int oneway;
    /** Tagged bicycle=no, or access=no without a bicycle exception. */
    final boolean noBikes;
    /** "path", "track", "bridleway", ... */
    final String highway;
    final double[] lat;
    final double[] lon;
    final double minLat, maxLat, minLon, maxLon;

    Trail(String key, long id, String name, int scale, int imba, int oneway, boolean noBikes, String highway,
            double[] lat, double[] lon) {
        this.key = key;
        this.id = id;
        this.name = name;
        this.scale = scale;
        this.imba = imba;
        this.oneway = oneway;
        this.noBikes = noBikes;
        this.highway = highway;
        this.lat = lat;
        this.lon = lon;
        double a = 90, b = -90, c = 180, d = -180;
        for (int i = 0; i < lat.length; i++) {
            a = Math.min(a, lat[i]);
            b = Math.max(b, lat[i]);
            c = Math.min(c, lon[i]);
            d = Math.max(d, lon[i]);
        }
        minLat = a;
        maxLat = b;
        minLon = c;
        maxLon = d;
    }

    boolean graded() { return scale >= 0 || imba >= 0; }

    /** From a trail file the rider imported, not OpenStreetMap (imported ids are negative). */
    boolean imported() { return id < 0; }

    /** The badge text: "S2" for mtb:scale, the IMBA rating's short name, or "?" when unrated. */
    String label() {
        if (scale >= 0) return "S" + scale;
        if (imba >= 0) return new String[] {"Easiest", "Easy", "Inter.", "Hard", "Extreme"}[imba];
        if (imported() && "track".equals(highway)) return "Road";
        return "?";
    }

    /** A few words on the difficulty, for the field's second line. */
    String difficulty() {
        if (imported()) {
            if (imba >= 0) return new String[] {"easiest", "easy", "intermediate", "difficult", "extreme"}[imba];
            if ("cycleway".equals(highway)) return "bike path";
            return "track".equals(highway) ? "dirt road" : "no grade in the trail file";
        }
        if (scale >= 0) {
            return new String[] {"easy", "moderate", "hard", "very hard", "extreme", "extreme", "unrideable"}[scale];
        }
        if (imba >= 0) {
            return new String[] {"easiest (IMBA)", "easy (IMBA)", "intermediate (IMBA)", "very difficult (IMBA)",
                    "extremely difficult (IMBA)"}[imba];
        }
        return "no MTB grade";
    }

    /**
     * Color by difficulty. mtb:scale follows the European convention (S0 green, S1 blue, S2 red, S3 black, S4 and up
     * purple); IMBA uses its own green circle, blue square, black diamond and double black diamond.
     */
    /**
     * A coloured dot for the difficulty in alerts, or "" without a grade. Black is a ◆ in the text colour: a black
     * dot disappears on the dark alert.
     */
    String dot() {
        switch (color()) {
            case GREEN: return "\uD83D\uDFE2";
            case BLUE: return "\uD83D\uDD35";
            case RED: return "\uD83D\uDD34";
            case BLACK: return "\u25C6";
            case PURPLE: return "\uD83D\uDFE3";
            default: return "";
        }
    }

    int color() {
        if (noBikes) return GRAY;
        if (scale >= 0) return new int[] {GREEN, BLUE, RED, BLACK, PURPLE, PURPLE, PURPLE}[scale];
        if (imba >= 0) return new int[] {GREEN, GREEN, BLUE, BLACK, BLACK}[imba];
        return GRAY;
    }

    String displayName() {
        if (name != null) return name;
        return "track".equals(highway) ? "Unnamed track" : "Unnamed trail";
    }
}
