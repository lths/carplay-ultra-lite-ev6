package ioniq6.cpclimate;

import java.util.Locale;

final class VehicleReading {
    static final String NONE = "—";

    static final double KM_PER_MILE = 1.609344;

    /**
     * A battery level in percent; NONE outside 0-100 (the car answers 0 or garbage while its CAN side is asleep).
     * Rounded down, as the cluster does (the car said 90.5 while the cluster showed 90; 2026-11-10).
     */
    static String percent(float soc) {
        if (Float.isNaN(soc) || soc <= 0f || soc > 100.5f) return NONE;
        return (int) Math.floor(Math.min(soc, 100f)) + " %";
    }

    /**
     * A distance the car gives in km, in the unit the car is set to; NONE for a negative or absurd one. Rounded
     * down, as the cluster does (17315.8 km is 10,759.6 mi: the cluster showed 10,759).
     */
    static String distance(double km, boolean miles) {
        if (Double.isNaN(km) || km < 0 || km > 2000000) return NONE;
        long n = (long) Math.floor(miles ? km / KM_PER_MILE : km);
        return String.format(Locale.US, "%,d %s", n, miles ? "mi" : "km");
    }
}
