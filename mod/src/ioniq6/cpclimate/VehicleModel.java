package ioniq6.cpclimate;

import java.util.Locale;

/** Presentation only. Never use a model label to authorize vehicle commands. */
final class VehicleModel {
    final String make, model;
    private VehicleModel(String make, String model) { this.make = make; this.model = model; }

    static VehicleModel detect(String product) {
        String code = product == null ? "" : product.toUpperCase(Locale.US).split("[._-]", 2)[0];
        String[][] groups = {
            {"Hyundai", "CEEV:Ioniq 6", "CE:Ioniq 6", "NEEV:Ioniq 5", "NE:Ioniq 5", "LX2:Palisade",
                "CN7:Elantra", "OS:Kona", "NX4:Tucson", "DN8:Sonata", "TM:Santa Fe", "SU2:Creta", "AE:Ioniq"},
            {"Kia", "CVEV:EV6", "CV:EV6", "DL3:K5", "SG2:Niro", "DE:Niro", "NQ5:Sportage", "KA4:Carnival",
                "ON:Telluride", "MQ4:Sorento", "BD:Forte", "SP2:Seltos", "SK3:Soul", "CK:Stinger"},
            {"Genesis", "JW:GV60", "JK1:GV70", "JX1:GV80", "IK:G70", "RG3:G80", "HI:G90"}
        };
        for (String[] group : groups) for (int i = 1; i < group.length; i++) {
            String[] item = group[i].split(":");
            if (code.matches(item[0] + "(EV|HEV|PHEV)?[0-9]*")) return new VehicleModel(group[0], item[1]);
        }
        return new VehicleModel("", "Vehicle");
    }

    static VehicleModel current() {
        for (String key : new String[] {"ro.build.product", "ro.product.vcrm.model", "ro.product.vehicleinfo",
                "ro.product.device"}) {
            String value = CarApi.property(key);
            for (String token : value.split("[_ ]")) {
                VehicleModel result = detect(token);
                if (!result.make.isEmpty()) return result;
            }
        }
        // This distribution and its embedded fallback description target the US EV6.
        return detect("CVEV");
    }
}
