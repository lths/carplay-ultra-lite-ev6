package ioniq6.cpclimate;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.view.View;
import static ioniq6.cpclimate.EvData.format;

/** Head-unit graphics only. All coordinates are in a 1200 x 260 landscape viewport. */
final class EvPanel extends View {
    static final String[] PAGES = {"Overview", "Energy", "Trip", "Vehicle", "History", "System"};
    private static final int INK = 0xfff3f7fa, DIM = 0xffb3c6d2, MINT = 0xff77dcc8, WARN = 0xffffba7b;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private DashboardVehicle.Snapshot sample;
    private EvData data;
    private ChargingData.Sample charge;
    private boolean miles, fahrenheit;
    private double remaining;
    private int page, offset;

    EvPanel(Context context) { super(context); }

    void show(int selected, DashboardVehicle.Snapshot current, ChargingData.Sample energy,
              boolean useMiles, boolean useF, double remainingKm) {
        if (page != selected) offset = 0;
        page = selected;
        sample = current;
        data = current.data;
        charge = energy;
        miles = useMiles;
        fahrenheit = useF;
        remaining = remainingKm;
        setContentDescription(PAGES[page] + (page == 4 ? ", tap for more entries" : ""));
        invalidate();
    }

    void advance() {
        if (page == 4) {
            offset += 5;
            if (offset >= data.text("history").split("\n").length) offset = 0;
            invalidate();
        }
    }

    private void text(Canvas c, String value, float x, float y, int size, int color, int width) {
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(color);
        pen.setTypeface(size >= 20 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        pen.setTextSize(size);
        float measured = pen.measureText(value);
        if (measured > width) pen.setTextSize(size * width / measured);
        c.drawText(value, x, y, pen);
    }

    private void box(Canvas c, int x, int w) {
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(0xff1b2a36);
        c.drawRoundRect(new RectF(x, 0, x + w, 260), 12, 12, pen);
    }

    private void metric(Canvas c, int x, int y, String title, String value) {
        text(c, title, x, y, 15, DIM, 248);
        text(c, value, x, y + 34, 27, INK, 248);
    }

    private String distance(double km, String suffix) {
        if (!(km >= 0)) return "—";
        return format("%.1f %s%s", miles ? km / VehicleReading.KM_PER_MILE : km, miles ? "mi" : "km", suffix);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (sample == null || page == 0) return;
        c.save();
        c.scale(getWidth() / 1200f, getHeight() / 260f);
        box(c, 0, 594);
        box(c, 606, 594);
        switch (page) {
            case 1:
                String temp = Double.isNaN(sample.minimum) ? "—" :
                        format("%.0f°%s", fahrenheit ? sample.minimum * 1.8 + 32 : sample.minimum, fahrenheit ? "F" : "C");
                metric(c, 24, 29, ChargingData.label(charge.state) + "  ·  " + sample.soc(),
                        charge.power == null ? "—" : format("%.1f kW", charge.power));
                metric(c, 308, 29, "Time left", ChargingData.duration(charge.minutes));
                metric(c, 24, 108, "AC / DC targets  ·  beta", data.percent("SLOW") + " / " + data.percent("QUICK"));
                metric(c, 308, 108, "Minimum cell temperature", temp);
                metric(c, 24, 187, "Added  ·  estimate", data.quantity("added", "kWh"));
                metric(c, 308, 187, "Thermal management", DashboardVehicle.conditioningLabel(sample.readings));
                plot(c, true);
                break;
            case 2:
                metric(c, 24, 30, "Observed trip", distance(data.number("tripKm"), ""));
                metric(c, 310, 30, "Efficiency  ·  estimate", distance(data.number("eff"), "/kWh"));
                metric(c, 24, 111, "Time observed", Double.isNaN(data.number("tripKm")) ? "—" :
                        format("%d min", data.integer("seconds") / 60));
                metric(c, 310, 111, "Net use  ·  estimate", data.quantity("used", "kWh"));
                double arrival = EvData.arrival(data.number("soc"), data.number("range"), remaining);
                metric(c, 24, 193, "Remaining  ·  manual", distance(remaining, ""));
                metric(c, 310, 193, "Arrival SOC  ·  estimate", Double.isNaN(arrival) ? "—" :
                        arrival < 0 ? "Beyond range" : format("~%.0f%%", arrival));
                metric(c, 630, 30, "Propulsion  ·  inferred", data.quantity("drive", "kWh"));
                metric(c, 910, 30, "Cabin climate", data.quantity("hvacKwh", "kWh"));
                metric(c, 630, 111, "Accessories & pack", data.quantity("otherKwh", "kWh"));
                metric(c, 910, 111, "Battery profile", data.quantity("capacity", "kWh"));
                text(c, "Live demand", 630, 193, 15, DIM, 200);
                text(c, "Cabin " + data.quantity("climate", "W") + "    Other " + data.quantity("other", "W")
                        + "    Pack " + data.quantity("pack", "W"), 630, 224, 19, MINT, 540);
                break;
            case 3:
                body(c);
                plug(c, charge);
                metric(c, 630, 30, "12V battery", sample.aux() + (data.fields.containsKey("low") ? "  ·  Low" : ""));
                text(c, "Charge connection", 910, 30, 15, DIM, 207);
                text(c, charge.connector == null ? ChargingData.label(charge.state) : charge.connector, 910, 64, 27, INK, 207);
                metric(c, 630, 111, "Odometer", VehicleReading.distance(data.number("odo"), miles));
                metric(c, 910, 111, "Driving range", VehicleReading.distance(data.number("range"), miles));
                text(c, "Tire pressure", 630, 193, 15, DIM, 240);
                text(c, "See Kia’s tire pressure display", 630, 224, 20, INK, 540);
                break;
            case 4:
                String[] entries = data.text("history").split("\n");
                if (offset >= entries.length) offset = 0;
                text(c, "Observed sessions", 24, 34, 22, INK, 305);
                text(c, entries.length > 5 ? format("%d / %d    Tap to page", offset / 5 + 1, (entries.length + 4) / 5)
                        : "Newest first", 391, 33, 16, MINT, 184);
                for (int i = 0; i < 5 && offset + i < entries.length; i++)
                    text(c, entries[offset + i], 24, 78 + i * 39, 18, i == 0 ? MINT : INK, 545);
                plot(c, false);
                break;
            case 5:
                boolean live = data.fresh(SystemClock.elapsedRealtime());
                metric(c, 24, 30, "EV6 data service", live ? format("%d s ago", (SystemClock.elapsedRealtime() - data.at) / 1000) : "Unavailable");
                metric(c, 310, 30, "HMG-API", sample.readings.isEmpty() ? "Unavailable" : "Responding");
                text(c, "Receiver and vehicle counters", 24, 106, 15, DIM, 534);
                text(c, data.text("status"), 24, 139, 17, MINT, 540);
                text(c, "Firmware", 24, 190, 15, DIM, 180);
                text(c, android.os.Build.DISPLAY, 24, 223, 19, INK, 534);
                String[] features = {"Charging state", "Power / time", "Energy model", "Body feedback", "Minimum cell temperature"};
                boolean[] present = {charge.state != ChargingData.State.UNKNOWN, charge.power != null && charge.minutes != null,
                        data.fields.containsKey("capacity"), data.fields.containsKey("doors"), !Double.isNaN(sample.minimum)};
                for (int i = 0; i < features.length; i++) {
                    text(c, features[i], 630, 36 + i * 39, 18, INK, 340);
                    text(c, present[i] ? "Available" : "No reading", 1030, 36 + i * 39, 17, present[i] ? MINT : DIM, 135);
                }
                text(c, "Cluster and HUD directions are managed by Wireless.", 630, 236, 16, DIM, 540);
                break;
        }
        c.restore();
    }

    private void plot(Canvas c, boolean charging) {
        String points = data.text(charging ? "curve" : "trend");
        text(c, charging ? "Latest charge   /   kW by SOC" : "12V battery   /   charge percentage", 630, 37, 22, INK, 530);
        float max = charging ? 50 : 100;
        String[] rows = points.split(" ");
        float[] xs = new float[rows.length], ys = new float[rows.length];
        int n = 0;
        for (String row : rows) {
            int split = row.indexOf(',');
            if (split < 1) continue;
            try {
                float x = Float.parseFloat(row.substring(0, split)), y = Float.parseFloat(row.substring(split + 1));
                if (!(x >= 0 && x <= 100 && y >= 0 && y <= (charging ? 400 : 100))) continue;
                xs[n] = x;
                ys[n++] = y;
                max = Math.max(max, 50 * (float)Math.ceil(y / 50));
            } catch (NumberFormatException bad) { /* Ignore an unreadable point. */ }
        }
        if (charging && charge.evseReady != null)
            text(c, charge.evseReady ? "EVSE ready" : "EVSE not ready", 997, 36, 17, DIM, 174);
        if (n == 0) {
            text(c, charging ? "Waiting for charging power and SOC" : "Waiting for 12V samples", 630, 144, 19, DIM, 520);
            return;
        }
        for (int i = 0; i <= 4; i++) {
            int y = 208 - i * 35;
            text(c, format("%.0f", max * i / 4), 630, y + 5, 14, DIM, 42);
            pen.setColor(0xff385060);
            pen.setStrokeWidth(1);
            c.drawLine(680, y, 1166, y, pen);
        }
        float prevX = 0, prevY = 0;
        for (int i = 0; i < n; i++) {
            float x = 680 + xs[i] * 486 / (charging ? 100 : Math.max(1, n - 1));
            float y = 208 - ys[i] * 140 / max;
            pen.setColor(MINT);
            pen.setStrokeWidth(3);
            if (charging && i > 0 && xs[i] - xs[i - 1] <= 1) c.drawLine(prevX, prevY, x, y, pen);
            c.drawCircle(x, y, 3.5f, pen);
            prevX = x;
            prevY = y;
        }
        text(c, charging ? "0%" : "Oldest", 676, 238, 15, DIM, 110);
        text(c, charging ? "100%" : "Latest", 1116, 238, 15, DIM, 70);
    }

    private void plug(Canvas c, ChargingData.Sample energy) {
        boolean active = energy.state == ChargingData.State.CHARGING;
        boolean disconnected = "Disconnected".equals(energy.connector) || energy.state == ChargingData.State.DISCONNECTED;
        pen.setColor(active ? MINT : disconnected ? DIM : energy.connector == null ? 0xff597080 : INK);
        pen.setStrokeWidth(4);
        c.drawLine(1137, 23, 1137, 35, pen);
        c.drawLine(1153, 23, 1153, 35, pen);
        c.drawRoundRect(new RectF(1131, 35, 1159, 54), 5, 5, pen);
        c.drawLine(1145, 54, 1145, 64, pen);
        if (active) text(c, "ON", 1135, 49, 12, 0xff111a22, 20);
    }

    private void body(Canvas c) {
        String states = data.text("doors");
        if (states.length() != 10) states = "??????????";
        // Plan view, front at left. Driver side is above the centerline on a left-hand-drive EV6.
        Path shell = new Path();
        shell.moveTo(74, 130);
        shell.quadTo(80, 65, 152, 64);
        shell.cubicTo(250, 55, 372, 58, 484, 68);
        shell.quadTo(522, 72, 522, 130);
        shell.quadTo(522, 188, 484, 192);
        shell.cubicTo(372, 202, 250, 205, 152, 196);
        shell.quadTo(80, 195, 74, 130);
        pen.setColor(0xff7591a3);
        c.drawPath(shell, pen);
        pen.setColor(0xff182632);
        c.drawRoundRect(new RectF(176, 75, 453, 185), 53, 53, pen);
        pen.setColor(0xff415b6d);
        c.drawRoundRect(new RectF(238, 84, 407, 176), 24, 24, pen);
        text(c, "EV6", 294, 139, 26, INK, 65);
        for (int i = 0; i < 6; i++) {
            int x = i == 4 ? 503 : i == 5 ? 86 : i < 2 ? 205 : 343;
            int y = i >= 4 ? 104 : i % 2 == 0 ? 59 : 194;
            char open = states.charAt(i + 4);
            int color = open == '1' ? WARN : open == '0' ? MINT : DIM;
            pen.setColor(color);
            c.drawRoundRect(new RectF(x, y, x + (i >= 4 ? 7 : 96), y + (i >= 4 ? 52 : 7)), 3, 3, pen);
            String label = open == '1' ? "Open" : open == '0' ? "Closed" : "—";
            if (i >= 4) {
                text(c, i == 4 ? "Trunk" : "Hood", i == 4 ? 530 : 12, 122, 15, DIM, 54);
                text(c, label, i == 4 ? 530 : 12, 146, 16, color, 55);
            } else {
                char lock = states.charAt(i);
                String lockText = lock == '1' ? "unlocked" : lock == '0' ? "locked" : "—";
                text(c, label + " / " + lockText, x - 11, i % 2 == 0 ? 36 : 234, 15, color, 123);
            }
        }
        text(c, "Left", 22, 36, 16, DIM, 100);
        text(c, "Right", 22, 234, 16, DIM, 100);
    }
}
