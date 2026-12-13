package ioniq6.cpclimate;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.widget.EditText;
import android.text.InputType;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

public final class DashboardActivity extends Activity {
    private static final String DIPO_WIDGET = "com.hkmc.dipoaudio.widgetupdate";
    private static final String REQUEST_WIDGET = "com.hkmc.request.widgetupdate";
    private static final int BG = 0xff111a22, CARD = 0xff1b2a36, INSET = 0xff293c4b;
    private static final int INK = 0xfff3f7fa, MUTED = 0xffbdcbd5, MINT = 0xff77dcc8;
    private final Handler ui = new Handler();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(2), new ThreadPoolExecutor.AbortPolicy());
    private final ThreadPoolExecutor mediaWorker = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS,
            new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
    private final Button[] transport = new Button[DashboardMediaProtocol.Action.values().length];
    private DashboardMediaProtocol.State mediaState = DashboardMediaProtocol.OFF;
    private DashboardVehicle vehicle; // only used on the worker
    private volatile int generation;
    private DashboardVehicle.Snapshot snapshot;
    private ChargingData.Sample charge = new ChargingData.Sample();
    private boolean polling, listening;
    private AlertDialog dialog;
    private TextView driver, passenger, media, navigation, battery, range, charging, conditioning, title, artist;
    private Button mediaDown, mediaUp, navDown, navUp, conditioningButton, portButton;
    private ProgressBar batteryBar;
    private ImageView art;
    private final Runnable tick = () -> refresh();
    private final Runnable mediaTick = () -> refreshMedia();
    private final BroadcastReceiver nowPlaying = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { displayTrack(intent); }
    };
    private final Runnable clearTrack = () -> displayTrack(null);
    private long chargeAt;
    private SharedPreferences preferences;
    private LinearLayout overview, strip;
    private Button leftSeat, rightSeat, wheel, fan;
    private final Button[] tabs = new Button[EvPanel.PAGES.length];
    private EvPanel detail;
    private int page;
    private double destination = Double.NaN;
    private long destinationStart = -1;
    private final Runnable expire = () -> {
        if (polling) {
            charge = new ChargingData.Sample();
            chargeAt = 0;
            render(new DashboardVehicle.Snapshot());
        }
    };

    @Override protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN, WindowManager.LayoutParams.FLAG_FULLSCREEN);
        preferences = getSharedPreferences("dashboard", MODE_PRIVATE);
        createLayout();
        page = Math.max(0, Math.min(tabs.length - 1, preferences.getInt("start", 0)));
        render(new DashboardVehicle.Snapshot());
    }

    @Override protected void onResume() {
        super.onResume();
        generation++;
        polling = true;
        chargeAt = 0;
        charge = new ChargingData.Sample();
        render(new DashboardVehicle.Snapshot());
        ui.removeCallbacks(tick);
        ui.post(tick);
        ui.post(mediaTick);
        registerReceiver(nowPlaying, new IntentFilter(DIPO_WIDGET));
        listening = true;
        sendBroadcast(new Intent(REQUEST_WIDGET));
    }

    @Override protected void onPause() {
        generation++;
        polling = false;
        worker.getQueue().clear();
        mediaWorker.getQueue().clear();
        ui.removeCallbacks(tick);
        ui.removeCallbacks(mediaTick);
        ui.removeCallbacks(expire);
        ui.removeCallbacks(clearTrack);
        if (listening) {
            unregisterReceiver(nowPlaying);
            listening = false;
        }
        mediaState = DashboardMediaProtocol.OFF;
        updateTransport();
        displayTrack(null);
        if (dialog != null) dialog.dismiss();
        super.onPause();
    }

    @Override protected void onDestroy() {
        worker.shutdownNow();
        mediaWorker.shutdownNow();
        super.onDestroy();
    }

    private void refreshMedia() {
        if (!polling) return;
        final int owner = generation;
        try {
            mediaWorker.execute(() -> {
                if (owner != generation) return;
                DashboardMediaProtocol.State latest;
                try { latest = DashboardMediaLink.status(this); }
                catch (IOException | RuntimeException unavailable) { latest = DashboardMediaProtocol.OFF; }
                final DashboardMediaProtocol.State state = latest;
                ui.post(() -> {
                    if (owner != generation) return;
                    setMediaState(state);
                    ui.postDelayed(mediaTick, 1000);
                });
            });
        } catch (RejectedExecutionException busy) {
            ui.postDelayed(mediaTick, 250);
        }
    }

    private void setMediaState(DashboardMediaProtocol.State state) {
        long previous = mediaState.session;
        mediaState = state;
        updateTransport();
        if (previous != 0 && previous != state.session) displayTrack(null);
        if (state.session != 0 && previous != state.session) sendBroadcast(new Intent(REQUEST_WIDGET));
    }

    private void updateTransport() {
        for (DashboardMediaProtocol.Action action : DashboardMediaProtocol.Action.values()) {
            transport[action.ordinal()].setEnabled(mediaState.has(action));
        }
    }

    private void pressMedia(DashboardMediaProtocol.Action action) {
        if (!mediaState.has(action)) return;
        final int owner = generation;
        final long session = mediaState.session;
        try {
            mediaWorker.execute(() -> {
                if (owner != generation) return;
                boolean accepted;
                try { accepted = DashboardMediaLink.press(this, session, action); }
                catch (IOException | RuntimeException unavailable) { accepted = false; }
                if (!accepted) ui.post(() -> {
                    if (owner != generation || mediaState.session != session) return;
                    message("CarPlay control unavailable");
                });
            });
        } catch (RejectedExecutionException busy) {
            // A queued tap or status read is still being handled.
        }
    }

    private void refresh() {
        if (!polling) return;
        final int owner = generation;
        final long now = android.os.SystemClock.elapsedRealtime();
        boolean includeCharge = chargeAt == 0 || now - chargeAt >= 5000;
        try {
            worker.execute(() -> {
                if (owner != generation) return;
                DashboardVehicle.Snapshot next = new DashboardVehicle.Snapshot();
                try { next = vehicle().read(this, includeCharge); }
                catch (RuntimeException unavailable) { /* Display unknown values if a service times out. */ }
                final DashboardVehicle.Snapshot result = next;
                ui.post(() -> {
                    if (owner != generation) return;
                    long elapsed = android.os.SystemClock.elapsedRealtime();
                    if (elapsed - now >= EvData.MAX_AGE || (result.data.at >= 0 && !result.data.fresh(elapsed))) {
                        expire.run();
                        ui.postDelayed(tick, 1500);
                        return;
                    }
                    if (includeCharge || result.charge != null) {
                        chargeAt = result.data.at >= 0 ? result.data.at : now;
                        charge = result.charge == null ? new ChargingData.Sample() : result.charge;
                    }
                    render(result);
                    ui.removeCallbacks(expire);
                    ui.postDelayed(expire, Math.max(1, EvData.MAX_AGE - (elapsed - Math.min(now, chargeAt))));
                    ui.postDelayed(tick, 1500);
                });
            });
        } catch (RejectedExecutionException busy) {
            ui.postDelayed(tick, 250);
        }
    }

    private DashboardVehicle vehicle() {
        if (vehicle == null) vehicle = new DashboardVehicle();
        return vehicle;
    }

    interface Action { String run() throws Exception; }

    private void submit(Action action) {
        final int owner = generation;
        try {
            worker.execute(() -> {
                if (owner != generation) return;
                String answer;
                try { answer = action.run(); }
                catch (Exception unavailable) {
                    answer = unavailable.getMessage();
                    if (answer == null || answer.length() > 180) answer = "Vehicle control unavailable";
                }
                final String result = answer;
                ui.post(() -> {
                    if (owner != generation) return;
                    if (result != null && !result.isEmpty()) message(result);
                });
            });
        } catch (RejectedExecutionException busy) {
            message("Vehicle control busy");
        }
    }

    private void render(DashboardVehicle.Snapshot values) {
        snapshot = values;
        driver.setText(values.driver);
        passenger.setText(values.passenger);
        media.setText(level(values.media));
        navigation.setText(level(values.navigation));
        mediaDown.setEnabled(values.canSetVolume && values.media > 0);
        mediaUp.setEnabled(values.canSetVolume && values.media >= 0 && values.media < DashboardVehicle.VOLUME_MAX);
        navDown.setEnabled(values.canSetVolume && values.navigation > 0);
        navUp.setEnabled(values.canSetVolume && values.navigation >= 0 && values.navigation < DashboardVehicle.VOLUME_MAX);
        String soc = values.soc();
        battery.setText(soc);
        batteryBar.setProgress(VehicleReading.NONE.equals(soc) ? 0 : Integer.parseInt(soc.substring(0, soc.length() - 1)));
        EvData data = values.data;
        String distance = data.fields.containsKey("range") ? VehicleReading.distance(data.number("range"), miles()) : values.range;
        range.setText(VehicleReading.NONE.equals(distance) ? "Range —" : distance + " range");
        String status = ChargingData.label(charge.state);
        if (charge.connector != null && charge.state != ChargingData.State.DISCONNECTED) status += " · " + charge.connector;
        if (charge.state == ChargingData.State.CHARGING) {
            if (charge.power != null) status += String.format(Locale.US, " · %.1f kW", charge.power);
            if (charge.minutes != null) status += " · " + ChargingData.duration(charge.minutes) + " left";
        }
        charging.setText(status);
        conditioning.setText(DashboardVehicle.conditioningLabel(values.readings)
                + (data.fields.containsKey("low") ? "    ·    Low 12V battery   " + values.aux() : ""));
        leftSeat.setText("Driver   " + values.driver + "   ·   " + seatLabel(values.readings.get("seat_state.driver"), false));
        rightSeat.setText("Passenger   " + values.passenger + "   ·   " + seatLabel(values.readings.get("seat_state.passenger"), false));
        String heat = values.readings.get("wheel_heat");
        wheel.setText("Wheel   ·   " + ("1".equals(heat) ? "Heated" : "0".equals(heat) ? "Off" : "—"));
        fan.setText("Fan   ·   " + (values.fan == 0 ? "Off" : level(values.fan)));
        strip.setVisibility(preferences.getBoolean("strip", true) ? View.VISIBLE : View.GONE);
        overview.setVisibility(page == 0 ? View.VISIBLE : View.GONE);
        detail.setVisibility(page == 0 ? View.GONE : View.VISIBLE);
        for (int i = 0; i < tabs.length; i++) tabs[i].setTextColor(page == i ? MINT : INK);
        double remaining = destination - data.number("odo");
        if (remaining < 0 || android.os.SystemClock.elapsedRealtime() - destinationStart > 86400000L)
            destination = remaining = Double.NaN;
        detail.show(page, values, charge, miles(), preferences.getBoolean("fahrenheit", false), remaining);
        conditioningButton.setEnabled(values.conditioningEnabled);
        portButton.setEnabled("1".equals(values.readings.get("gear.park")));
    }

    private void displayTrack(Intent intent) {
        ui.removeCallbacks(clearTrack);
        if (intent == null || !intent.getBooleanExtra("valid_media", false)) {
            title.setText("Now playing");
            artist.setText("Track details unavailable");
            art.setImageDrawable(null);
            art.setVisibility(View.GONE);
            return;
        }
        String track = intent.getStringExtra("filename");
        title.setText(track == null || track.trim().isEmpty() ? "Now playing" : track.substring(0, Math.min(track.length(), 140)));
        String performer = intent.getStringExtra("artist_name");
        artist.setText(performer == null ? "" : performer.substring(0, Math.min(performer.length(), 140)));
        Bitmap bitmap = thumbnail(intent.getByteArrayExtra("artwork_raw_image"));
        art.setImageBitmap(bitmap);
        art.setVisibility(bitmap == null ? View.GONE : View.VISIBLE);
        // A stopped source cannot leave its track on the screen indefinitely.
        ui.postDelayed(clearTrack, 180000);
    }

    private static Bitmap thumbnail(byte[] bytes) {
        if (bytes == null || bytes.length == 0 || bytes.length > 768 * 1024) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        int longest = Math.max(options.outWidth, options.outHeight);
        if (longest <= 0 || longest > 8192) return null;
        for (options.inSampleSize = 1; longest / options.inSampleSize > 240; options.inSampleSize *= 2) { }
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private void createLayout() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BG);
        LinearLayout root = column();
        root.setPadding(dp(16), dp(13), dp(16), dp(13));
        scroll.addView(root);
        setContentView(scroll);

        LinearLayout pages = row();
        pages.setGravity(Gravity.CENTER_VERTICAL);
        root.addView(pages, matchWrap());
        pages.addView(label("EV6   ", 20, MINT, true));
        for (int i = 0; i < tabs.length; i++) {
            final int index = i;
            tabs[i] = shortcut(pages, EvPanel.PAGES[i], () -> { page = index; render(snapshot); }, false);
        }
        shortcut(pages, "Settings", this::settings, false);
        pages.setPadding(0, 0, 0, dp(7));
        detail = new EvPanel(this);
        detail.setOnClickListener(view -> detail.advance());
        root.addView(detail, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(252), 1));
        LinearLayout row = overview = row();
        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(252), 1));

        LinearLayout left = column();
        LinearLayout center = column();
        LinearLayout right = column();
        addCard(row, left, 1, 0);
        addCard(row, center, 2.6f, 10);
        addCard(row, right, 1, 10);

        driver = zone(left, "Driver", "Media volume", DashboardVehicle.MEDIA);
        passenger = zone(right, "Passenger", "Navigation volume", DashboardVehicle.NAVIGATION);

        center.addView(label("EV BATTERY", 13, MUTED, true));
        LinearLayout metrics = row();
        metrics.setGravity(Gravity.CENTER_VERTICAL);
        center.addView(metrics, matchWrap());
        battery = label("—", 43, MINT, true);
        metrics.addView(battery, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        range = label("Range —", 21, INK, true);
        range.setGravity(Gravity.RIGHT);
        metrics.addView(range);
        batteryBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        batteryBar.setMax(100);
        center.addView(batteryBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        charging = label("—", 15, INK, true);
        LinearLayout.LayoutParams chargeLine = matchWrap();
        chargeLine.topMargin = dp(6);
        center.addView(charging, chargeLine);
        conditioning = label("—", 13, MUTED, false);
        center.addView(conditioning, matchWrap());
        LinearLayout nowPlayingCard = column();
        nowPlayingCard.setBackground(shape(INSET, 7));
        nowPlayingCard.setPadding(dp(9), dp(4), dp(9), dp(4));
        LinearLayout.LayoutParams songSize = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        songSize.topMargin = dp(8);
        center.addView(nowPlayingCard, songSize);
        LinearLayout song = row();
        song.setGravity(Gravity.CENTER_VERTICAL);
        nowPlayingCard.addView(song, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        art = new ImageView(this);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setVisibility(View.GONE);
        LinearLayout.LayoutParams artwork = new LinearLayout.LayoutParams(dp(42), dp(42));
        artwork.rightMargin = dp(9);
        song.addView(art, artwork);
        LinearLayout metadata = column();
        song.addView(metadata, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        title = label("Now playing", 17, INK, true);
        artist = label("Track details unavailable", 13, MUTED, false);
        metadata.addView(title, matchWrap());
        metadata.addView(artist, matchWrap());
        LinearLayout playerControls = row();
        nowPlayingCard.addView(playerControls, matchWrap());
        transportButton(playerControls, DashboardMediaProtocol.Action.PREVIOUS, "Previous");
        transportButton(playerControls, DashboardMediaProtocol.Action.PLAY, "Play");
        transportButton(playerControls, DashboardMediaProtocol.Action.PAUSE, "Pause");
        transportButton(playerControls, DashboardMediaProtocol.Action.NEXT, "Next");

        strip = row();
        strip.setPadding(0, dp(7), 0, 0);
        root.addView(strip, matchWrap());
        leftSeat = shortcut(strip, "Driver", () -> frontSeat("driver"), false);
        fan = shortcut(strip, "Fan", this::openClimate, false);
        wheel = shortcut(strip, "Wheel", () -> choices("Steering wheel", new String[]{"Off", "On"},
                i -> submit(() -> vehicle().command("wheel_heat", i == 0 ? "off" : "on"))), false);
        rightSeat = shortcut(strip, "Passenger", () -> frontSeat("passenger"), false);
        LinearLayout shortcuts = row();
        LinearLayout.LayoutParams bar = matchWrap();
        bar.topMargin = dp(8);
        root.addView(shortcuts, bar);
        shortcut(shortcuts, "CarPlay", () -> open("com.daudio.app.dipo/.ui.DipoActivity"), true);
        shortcut(shortcuts, "Climate", this::openClimate, false);
        shortcut(shortcuts, "Seats & wheel", () -> comfort(), false);
        conditioningButton = shortcut(shortcuts, "Condition battery", () -> conditioning(), false);
        portButton = shortcut(shortcuts, "Open charge port", () -> submit(() -> vehicle().command("charge_door", "open")), false);
        shortcut(shortcuts, "Ambient light", () -> ambient(), false);
    }

    private void transportButton(LinearLayout row, DashboardMediaProtocol.Action action, String text) {
        Button control = button(text, action == DashboardMediaProtocol.Action.PLAY);
        control.setEnabled(false);
        control.setOnClickListener(view -> pressMedia(action));
        transport[action.ordinal()] = control;
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(44), 1);
        if (action != DashboardMediaProtocol.Action.PREVIOUS) size.leftMargin = dp(4);
        row.addView(control, size);
    }

    private TextView zone(LinearLayout container, String name, String volumeLabel, int stream) {
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        container.addView(label(name, 14, MUTED, true));
        TextView temperature = label("—", 35, INK, true);
        temperature.setGravity(Gravity.CENTER);
        container.addView(temperature, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        TextView caption = label(volumeLabel, 14, MUTED, false);
        caption.setGravity(Gravity.CENTER);
        container.addView(caption, matchWrap());
        TextView level = label("—", 24, INK, true);
        level.setGravity(Gravity.CENTER);
        container.addView(level, matchWrap());
        LinearLayout controls = row();
        container.addView(controls, matchWrap());
        Button down = button("−", false), up = button("+", false);
        down.setContentDescription(volumeLabel + " down");
        up.setContentDescription(volumeLabel + " up");
        down.setOnClickListener(view -> submit(() -> vehicle().adjust(stream, -1)));
        up.setOnClickListener(view -> submit(() -> vehicle().adjust(stream, 1)));
        controls.addView(down, new LinearLayout.LayoutParams(0, dp(44), 1));
        LinearLayout.LayoutParams end = new LinearLayout.LayoutParams(0, dp(44), 1);
        end.leftMargin = dp(4);
        controls.addView(up, end);
        if (stream == DashboardVehicle.MEDIA) {
            media = level;
            mediaDown = down;
            mediaUp = up;
        } else {
            navigation = level;
            navDown = down;
            navUp = up;
        }
        return temperature;
    }

    private void openClimate() {
        open("com.hkmc.telematics.service.apps.climate/.activities.UIClimate");
    }

    private boolean miles() {
        int preference = preferences.getInt("unit", 0);
        return preference == 0 ? snapshot.data.integer("unit") == 1 : preference == 2;
    }

    private void frontSeat(String seat) {
        int mode = preferences.getInt("seat", 0);
        if (mode == 0) choices("Seat comfort", new String[]{"Heating", "Ventilation"}, i -> seatMode(seat, i));
        else seatMode(seat, mode - 1);
    }

    private void seatMode(String seat, int mode) {
        seatLevels(("driver".equals(seat) ? "Driver" : "Passenger") + (mode == 0 ? " heat" : " ventilation"),
                mode == 0 ? "seat_heat" : "seat_vent", seat, new String[]{"Off", "Low", "Medium", "High"});
    }

    private void settings() {
        String[] units = {"Vehicle", "Kilometers", "Miles"};
        String[] seats = {"Ask", "Heating", "Ventilation"};
        boolean show = preferences.getBoolean("strip", true);
        boolean fahrenheit = preferences.getBoolean("fahrenheit", false);
        choices("Dashboard settings", new String[]{
                "Start page  ·  " + EvPanel.PAGES[preferences.getInt("start", 0)],
                "Distance  ·  " + units[preferences.getInt("unit", 0)],
                "Battery temperature  ·  " + (fahrenheit ? "°F" : "°C"),
                "Climate strip  ·  " + (show ? "Shown" : "Hidden"),
                "Seat shortcuts  ·  " + seats[preferences.getInt("seat", 0)],
                "Enter remaining trip distance"}, i -> {
            if (i == 0) choices("Start page", EvPanel.PAGES, index -> {
                preferences.edit().putInt("start", index).apply();
                page = index;
                render(snapshot);
            });
            if (i == 1) choices("Distance", units, index -> {
                preferences.edit().putInt("unit", index).apply();
                render(snapshot);
            });
            if (i == 2) preferences.edit().putBoolean("fahrenheit", !fahrenheit).apply();
            if (i == 3) preferences.edit().putBoolean("strip", !show).apply();
            if (i == 4) choices("Seat shortcuts", seats, index -> preferences.edit().putInt("seat", index).apply());
            if (i == 5) remainingDistance();
            render(snapshot);
        });
    }

    private boolean canEnterDistance() {
        return "1".equals(snapshot.readings.get("gear.park")) && snapshot.data.fields.containsKey("odo")
                && snapshot.data.fresh(android.os.SystemClock.elapsedRealtime());
    }

    private void remainingDistance() {
        if (!canEnterDistance()) { message("Requires Park and a live odometer"); return; }
        EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        boolean useMiles = miles();
        dialog = new AlertDialog.Builder(this).setTitle("Remaining distance in " + (useMiles ? "miles" : "kilometers"))
                .setView(input).setNegativeButton("Cancel", null).setNeutralButton("Clear", (d, which) -> {
                    destination = Double.NaN;
                    render(snapshot);
                }).setPositiveButton("Estimate", (d, which) -> {
                    if (!canEnterDistance()) { message("Requires Park and a live odometer"); return; }
                    double km = Double.NaN;
                    try { km = Double.parseDouble(input.getText().toString().replace(',', '.')); }
                    catch (NumberFormatException invalid) { /* Display the range hint below. */ }
                    if (useMiles) km *= VehicleReading.KM_PER_MILE;
                    if (!(km > 0 && km <= 5000)) { message("Enter a distance up to " + (useMiles ? "3106 mi" : "5000 km")); return; }
                    destination = snapshot.data.number("odo") + km;
                    destinationStart = android.os.SystemClock.elapsedRealtime();
                    page = 2;
                    render(snapshot);
                }).show();
    }

    private void comfort() {
        String[] names = {"Driver seat", "Passenger seat", "Left rear seat", "Right rear seat", "Steering wheel"};
        String[] seats = {"driver", "passenger", "rear_left", "rear_right"};
        String[] items = names.clone();
        for (int i = 0; i < seats.length; i++) {
            String step = snapshot.readings.get("seat_state." + seats[i]);
            items[i] += "  ·  " + seatLabel(step, i >= 2);
        }
        String wheel = snapshot.readings.get("wheel_heat");
        items[4] += "  ·  " + ("0".equals(wheel) ? "Off" : "1".equals(wheel) ? "On" : "—");
        choices("Seats & wheel", items, i -> {
            if (i == 4) choices(names[i], new String[]{"Off", "On"},
                    which -> submit(() -> vehicle().command("wheel_heat", which == 0 ? "off" : "on")));
            else if (i >= 2) seatLevels(names[i], "seat_heat", seats[i], new String[]{"Off", "Low", "High"});
            else choices(names[i], new String[]{"Heating", "Ventilation"}, mode ->
                    seatLevels(names[i], mode == 0 ? "seat_heat" : "seat_vent", seats[i],
                            new String[]{"Off", "Low", "Medium", "High"}));
        });
    }

    private static String seatLabel(String step, boolean rear) {
        if ("2".equals(step)) return "Off";
        if ("3".equals(step)) return "Vent low";
        if ("4".equals(step)) return "Vent medium";
        if ("5".equals(step)) return "Vent high";
        if ("6".equals(step)) return "Heat low";
        if ("7".equals(step) && !rear) return "Heat medium";
        if ("8".equals(step)) return "Heat high";
        return "—";
    }

    private void seatLevels(String name, String command, String seat, String[] levels) {
        choices(name, levels, i -> submit(() -> vehicle().command(command, seat, levels[i].toLowerCase(Locale.US))));
    }

    private void conditioning() {
        choices("Battery conditioning", new String[]{"Start", "Stop"}, i -> submit(() -> vehicle().conditioning(i == 0)));
    }

    private void ambient() {
        choices("Ambient light", new String[]{"Colour", "Brightness", "Restore vehicle setting"}, i -> {
            if (i == 2) submit(() -> vehicle().command("ambient_light", "release"));
            else if (i == 0) {
                String[] rgb = {"00aaaa", "0066ff", "9333cc", "ff6600", "ffffff"};
                choices("Ambient colour", new String[]{"Teal", "Blue", "Violet", "Orange", "White"},
                        c -> submit(() -> vehicle().ambient("color", rgb[c])));
            } else {
                choices("Ambient brightness", new String[]{"Off", "2", "4", "6", "8", "10"},
                        b -> submit(() -> vehicle().ambient("brightness", Integer.toString(b * 2))));
            }
        });
    }

    interface Choice { void select(int index); }

    private void choices(String heading, String[] items, Choice choice) {
        dialog = new AlertDialog.Builder(this).setTitle(heading).setItems(items, (d, i) -> choice.select(i))
                .setNegativeButton("Cancel", null).show();
    }

    private void open(String component) {
        try { startActivity(new Intent(Intent.ACTION_MAIN).setComponent(ComponentName.unflattenFromString(component))); }
        catch (RuntimeException unavailable) { message("Shortcut unavailable"); }
    }

    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_SHORT).show(); }
    private static String level(int value) { return value < 0 ? VehicleReading.NONE : Integer.toString(value); }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() { return new LinearLayout(this); }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private TextView label(String text, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void addCard(LinearLayout row, LinearLayout card, float weight, int margin) {
        card.setBackground(shape(CARD, 10));
        card.setPadding(dp(11), dp(9), dp(11), dp(9));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, weight);
        size.leftMargin = dp(margin);
        row.addView(card, size);
    }

    private Button shortcut(LinearLayout bar, String label, Runnable perform, boolean primary) {
        Button button = button(label, primary);
        button.setOnClickListener(view -> perform.run());
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(48), 1);
        size.leftMargin = dp(primary ? 0 : 5);
        bar.addView(button, size);
        return button;
    }

    private Button button(String text, boolean primary) {
        Button button = new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setTextSize(13);
        button.setPadding(dp(4), 0, dp(4), 0);
        button.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{0xff93a1ab, primary ? BG : INK}));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(CARD, 7));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(0xff639eab, 7));
        states.addState(new int[]{android.R.attr.state_focused}, shape(0xff527284, 7));
        states.addState(new int[0], shape(primary ? MINT : INSET, 7));
        button.setBackground(states);
        return button;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private int dp(int value) { return Math.round(getResources().getDisplayMetrics().density * value); }
}
