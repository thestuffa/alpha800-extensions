package alphaext.common;

import com.xcadey.sdk.RiderProfile;

import java.util.Locale;

/** Formats values in the rider's unit settings, falling back to metric before the profile arrives. */
public final class Units {
    private Units() {}

    public static boolean imperialDistance(RiderProfile profile) {
        return profile != null && profile.distanceUnit() == RiderProfile.UnitSystem.IMPERIAL;
    }

    public static boolean imperialElevation(RiderProfile profile) {
        return profile != null && profile.elevationUnit() == RiderProfile.UnitSystem.IMPERIAL;
    }

    public static boolean imperialTemperature(RiderProfile profile) {
        return profile != null && profile.temperatureUnit() == RiderProfile.UnitSystem.IMPERIAL;
    }

    /** Speed number without its unit, for example "18". */
    public static String speed(double metersPerSecond, RiderProfile profile) {
        double value = metersPerSecond * (imperialDistance(profile) ? 2.236936 : 3.6);
        return String.format(Locale.ROOT, "%.0f", value);
    }

    public static String speedUnit(RiderProfile profile) {
        return imperialDistance(profile) ? "mph" : "km/h";
    }

    /** "12.4 km", "850 m", "7.7 mi" or "0.3 mi". */
    public static String distance(double meters, RiderProfile profile) {
        if (imperialDistance(profile)) {
            double miles = meters / 1609.344;
            return String.format(Locale.ROOT, miles < 10 ? "%.1f mi" : "%.0f mi", miles);
        }
        if (meters < 1000) return String.format(Locale.ROOT, "%.0f m", meters);
        return String.format(Locale.ROOT, meters < 10_000 ? "%.1f km" : "%.0f km", meters / 1000);
    }

    /** "412 m" or "1352 ft". */
    public static String elevation(double meters, RiderProfile profile) {
        if (imperialElevation(profile)) return String.format(Locale.ROOT, "%.0f ft", meters * 3.28084);
        return String.format(Locale.ROOT, "%.0f m", meters);
    }

    /** "14°C" or "57°F". */
    public static String temperature(double celsius, RiderProfile profile) {
        if (imperialTemperature(profile)) return String.format(Locale.ROOT, "%.0f°F", celsius * 9 / 5 + 32);
        return String.format(Locale.ROOT, "%.0f°C", celsius);
    }
}
