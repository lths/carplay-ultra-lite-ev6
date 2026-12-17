package ioniq6.cpclimate;

import java.io.*;

/** Last confirmed display settings only. Reading this file never queues a vehicle command. */
final class ClimateMemory {
    private final File file;
    private String saved;

    ClimateMemory(File directory) { file = new File(directory, "cpc-climate-memory"); }

    private static Double target(String text) {
        if ("-".equals(text)) return null;
        double v = Double.parseDouble(text);
        if (!(v >= ClimateMap.LO && v <= ClimateMap.HI && v * 2 == Math.rint(v * 2)))
            throw new IllegalArgumentException();
        return v;
    }

    void load() {
        if (file.length() > 96) return;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            if (line == null || reader.readLine() != null) return;
            String[] fields = line.split(" ");
            if (fields.length != 4 || !"v1".equals(fields[0])) return;
            Double driver = target(fields[1]), passenger = target(fields[2]);
            int fan = Integer.parseInt(fields[3]);
            if (fan < 0 || fan > 8) return;
            ClimateMap.lastDriver = driver;
            ClimateMap.lastPassenger = passenger;
            ClimateMap.manualFan = fan;
            saved = line;
        } catch (IOException | IllegalArgumentException ignored) {}
    }

    void save() {
        Double driver = ClimateMap.lastDriver, passenger = ClimateMap.lastPassenger;
        String line = "v1 " + (driver == null ? "-" : driver) + " " + (passenger == null ? "-" : passenger)
                + " " + ClimateMap.manualFan;
        if (line.equals(saved)) return;
        File temp = new File(file.getPath() + ".tmp");
        try {
            try (FileWriter writer = new FileWriter(temp)) { writer.write(line); }
            if (temp.renameTo(file)) saved = line;
        } catch (IOException ignored) { temp.delete(); }
    }
}
