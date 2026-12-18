package ioniq6.cpclimate;

import hmgapi.hook.LoadedApp;
import hmgapi.hook.MethodHook;
import hmgapi.hook.ModContext;
import hmgapi.hook.ModEntry;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * CarPlay climate, milestone 1: DiPO tells the iPhone it speaks the vehicle state protocol
 * (the recipe adds vehicleStateProtocolInfo and displayPanels to /info and echoes the
 * feature in the SETUP reply) and logs the phone's SETUP requests, to see whether it then
 * asks for the vehicle state data streams. M2 accepts those streams (VsChannel); M3 answers
 * them as LIVI does (VehicleState). M4 puts the car's own climate on CarPlay both ways
 * (CarClimate): the car's state mirrored to the phone, the phone's changes sent to the car.
 *
 * Crash guard: each DiPO start that patches is recorded; after two starts within
 * ten minutes the patch is left out until a CarPlay session has run HEALTHY_MS.
 *
 * Based on LIVI by Lasse Heitgres (https://github.com/f-io/LIVI).
 */
public final class CpClimate extends ModEntry {
    static final String DIPO = Conditioning.DIPO_PROCESS;
    /** left in DiPO's files folder at each CarPlay session when adb_keepalive is on; svc/helper.sh acts on it */
    static final String ADB_REQUEST = "cpc-adb-req";
    /** shown on the Vehicle page; keep in step with mod.json */
    static final String VERSION = "1.3.3-ev6.25";
    static final String GUARD_FILE = "cp-climate-guard";
    static final long HEALTHY_MS = 60 * 1000L;
    /** the session's stream SETUPs come in after it has started */
    static final long COPY_DELAY_MS = 5000;
    static final int MAX_LINES = 600;
    /** log entries copied into HMG-API's saved log: the patched SETUP log, ours, DiPO's stream refusals */
    static final String[] MARKS = { "Setting up session", "cp-climate", "Unsupported stream type" };

    static ModContext mod;
    static final Set<String> copied = new HashSet<String>();
    static boolean busy;
    static CarPlayMedia media;
    static final ProjectionHealth health = new ProjectionHealth();
    private final SharedTheme sharedTheme = new SharedTheme();


    /**
     * In the zygote. Only with the experiment on at start (setting carplay_volume_slider): a hook on the car's
     * key entry in system_server (VolumeKeys). Passive intake proxy hooks are inherited by apps and activated
     * only in stock app processes; their local handoff never writes another app's private files.
     */
    @Override
    public void zygoteInit(ModContext m) {
        sharedTheme.apply(m, m.enabled());
        IntakeLearning.zygote(m);
        if (m.settingBoolean("carplay_volume_slider", false)) VolumeKeys.zygote(m);
    }

    @Override
    public void onEnabled(ModContext m, boolean enabled) {
        sharedTheme.apply(m, enabled);
    }

    @Override
    public void appLoaded(ModContext m, LoadedApp app) {
        if ("com.tcc.iap2server".equals(app.packageName)) {
            ThemeNative.install(m, app);
            return;
        }
        IntakeLearning.appLoaded(m, app);
        StockTrace.install(m, app);
        ClimatePopup.install(m, app);
        CarPlayCallPopup.install(m, app);
        if (!DIPO.equals(app.packageName)) return;
        mod = m;
        String receiver = ModContext.md5("/system/lib/libCarPlayCore.so");
        m.log("VEH version=" + VERSION + " profile=" + CarApi.receiverProfile(receiver) + " receiver=" + receiver + " wired=" + m.settingBoolean("wired_carplay", false));
        if (!CarApi.EV6_CORE.equals(receiver)) {
            m.log("VEH receiver patch withheld: unverified CarPlayCore build");
            return;
        }
        final android.content.Context context = app.context;
        final VideoContext video = new VideoContext(new VideoContext.Clock() {
            @Override public long now() { return android.os.SystemClock.elapsedRealtime(); }
        }, new VideoContext.Foreground() {
            @Override public String topPackage() {
                android.app.ActivityManager am = context == null ? null
                        : (android.app.ActivityManager) context.getSystemService(android.content.Context.ACTIVITY_SERVICE);
                List<android.app.ActivityManager.RunningTaskInfo> tasks = am == null ? null : am.getRunningTasks(1);
                return tasks == null || tasks.isEmpty() || tasks.get(0).topActivity == null
                        ? null : tasks.get(0).topActivity.getPackageName();
            }
        });
        File dir = app.context != null ? app.context.getFilesDir() : new File("/data/data/" + DIPO + "/files");
        final File filesDir = dir;
        clearExperiments(dir, m::log);
        new File(dir, ProjectionFeedback.VOLUME).delete();
        final File climateFeedback = new File(dir, ProjectionFeedback.CLIMATE);
        climateFeedback.delete();
        final VsChannel[] lanes = new VsChannel[2];
        final Projection projection = new Projection(video, filesDir, lanes, m::log);
        final File guard = new File(dir, GUARD_FILE);
        int starts = StartupGuard.record(guard, VERSION, System.currentTimeMillis(), m::log);
        if (starts <= 0) {
            m.error("crash guard: patch withheld, " + (starts == 0 ? "two starts within ten minutes"
                    : "cannot persist start history"), null);
        } else if (Negotiation.reset(dir, m::log)) {
            boolean ultra = m.settingBoolean("carplay_ultra", true)
                    && (!ThemeNative.shared(m) || sharedTheme.registered());
            m.log("VEH session provider=" + (CarPlayStart.requested(m) ? "experimental USB requested"
                    : ThemeNative.standalone(m) ? "stock USB" : "external"));
            m.log("VEH Ultra=" + ultra + " theme=" + (sharedTheme.registered() ? "Wireless shared"
                    : ThemeNative.shared(m) ? "shared unavailable" : ThemeNative.standalone(m) ? "standalone requested" : "external provider expected"));
            writeSize(dir, "100");
            writeDock(dir, "side".equals(m.settingString("dock_position", "bottom")) ? "2" : "1");
            writeVersion(dir, "950");                             // receiver version 950.7.1 in /info
            writeFlag(dir, "cpc-extras", true, "LIVI display extras");
            writeCluster(dir, "full");                            // the instrument panel with its plugin (climate overlay)
            String layout = ultra && m.settingBoolean("vehicle_page", true) ? m.settingString("carplay_layout", "fixed") : "fixed";
            ViewAreas.mode = "split".equals(layout) ? 4 : "dock".equals(layout) ? 3 : 0;
            ViewAreas.clear(dir);
            new File(dir, "cpc-area-live").delete();
            new File(dir, "cpc-area-profile").delete();
            VsChannel.liveAreas = ViewAreas.mode >= 3;
            writeWide(dir, Integer.toString(ViewAreas.mode));
            writeUltra(dir, ultra ? 2 : 0);                       // virtual cluster + the theme's display names
            boolean iapBridge = false, iap = false;               // iAP over CarPlay: an experiment, off
            writeFlag(dir, "cpc-iap", false, "iAPChannel");
            VehicleState.variant = ultra ? "DBX" : "";            // the theme's vehicle (Aston Martin DBX)
            boolean uiSync = ultra;                               // the theme's layouts, palettes and wallpapers
            writeFlag(dir, "cpc-uisync", uiSync, "uiSync (CarPlay theme layouts and palettes)");
            String profile = "livi_nonaudio".equals(m.settingString("audio_profile", "livi_all")) ? "livi_nonaudio" : "livi_all";
            writeFeatures(dir, ultra ? profile : "off");
            writeFlag(dir, "cpc-xfeat", ultra, "/info enhancedRequestCarUI");
            int extraBits = m.settingBoolean("video_playback", false) ? 1 : 0;
            VehicleDescription.vehicle = VehicleModel.current();
            VehicleDescription.rearTemperature = m.settingBoolean("rear_temperature", false);
            VehicleDescription.passengerVents = "passenger".equals(m.settingString("vent_card", "driver"));
            ClimateMap.restoreFan = m.settingBoolean("restore_manual_fan", false);
            VehicleDescription.seatCooling = m.settingBoolean("native_seat_cooling", true);
            CarClimate.useUsm = "usm".equals(m.settingString("wheel_backend", "vr"));
            if (!clearVideoParameters(dir)) {
                extraBits = 0;
                m.log("VIDEO playback disabled after startup cleanup failed");
            }
            if (!VideoMessages.revoke(dir, VideoMessages.ENABLE)) {
                m.error("receiver patch withheld because stale video capabilities could not be revoked", null);
                return;
            }
            writeNumber(dir, "cpc-hid", 0, "LIVI input devices in /info");   // on, iOS drew a knob-focus box
            // M2: the vehicle state data streams the native SETUP handler sends the phone to;
            // M3: answered from one VehicleState the two lanes share
            VsChannel.Log log = new VsChannel.Log() {
                @Override
                public void log(String msg) {
                    mod.log(msg);
                }
            };
            final android.os.Handler mediaHandler = new android.os.Handler(android.os.Looper.getMainLooper());
            media = new CarPlayMedia(new CarPlayMedia.Later() {
                @Override public void post(Runnable action, long delayMs) {
                    mediaHandler.postDelayed(action, delayMs);
                }
            }, log);
            VehicleState.mediaControls = media;
            if (context != null && DIPO.equals(app.processName)) DashboardMediaLink.start(context, media, () -> VehicleHub.snapshot(true));
            ChargingReader.configuredPowerUnit = m.settingString("charging_power_unit", "unverified");
            ChargingReader.configuredTimeUnit = m.settingString("charging_time_unit", "unverified");
            if (context != null && DIPO.equals(app.processName)) {
                try {
                    VehicleHub.instance = new VehicleHub(video, dir, m.settingBoolean("energy_history", true), log);
                    VehicleHub.instance.start();
                } catch (RuntimeException | LinkageError unavailable) { log.log("HEALTH telemetry unavailable"); }
            }
            VehicleEvents.enabled = m.settingBoolean("vehicle_notifications", true);
            VehicleState[] state = new VehicleState[1];
            for (int lane = 0; lane < 2; lane++) lanes[lane] = new VsChannel(lane, dir, log, state, lanes);
            // the car's page in CarPlay's Vehicle app (CarVehicle): set before the first session describes the car
            if (m.settingBoolean("vehicle_page", true)) {
                // plain rows in sections: what the description sent at connect holds (tools/MkVspi.java)
                String favorites = m.settingString("vehicle_favorites", "off");
                VehiclePage.tiles = "array".equals(favorites) || "dict".equals(favorites) ? favorites : "off";
                CarVehicle.tireCodes = m.settingBoolean("tire_diagnostics", false);
                CarVehicle.driveLog = m.settingBoolean("drive_log", false);
                try {
                    CarVehicle vehicle = new CarVehicle(app.context, dir, state, lanes, log, VERSION, video,
                            m.settingBoolean(Conditioning.SETTING, false), m.settingBoolean("rear_seat_heat", false));
                    VehicleState.page = vehicle.page;
                    vehicle.start();
                } catch (Throwable t) {
                    m.error("vehicle page left out", t);
                }
            }
            if (m.settingBoolean("dynamic_listeners", false)) CarClimate.resolveListeners(log);
            boolean automatic = m.settingBoolean("automatic_trim", true);
            boolean rear = m.settingBoolean("rear_seat_heat", false);
            boolean wheel = m.settingBoolean("native_wheel_heat", true);
            VehicleDescription.Trim trim = CarClimate.inspectTrim(automatic, rear, wheel, log);
            trim.publish();
            if (!writeVspi(dir, log)) {
                m.error("matching CarPlay description could not be written; receiver patch withheld", null);
                return;
            }
            if (!SessionStreams.clearAtStartup(dir)) {
                m.error("stale stream credentials could not be removed, receiver patch withheld", null);
                return;
            }
            if (m.settingBoolean("native_room", false)) NativeRoom.install(m);
            VideoUi.out = log;
            VideoUi.enabled = false;
            if ((extraBits & 1) != 0) {
                writeNumber(dir, "cpc-video-nosound", 1, "video sound uses the phone's CarPlay audio");
                writeNumber(dir, "cpc-video-nopicture", 0, "video picture");
                writeNumber(dir, "cpc-video-nosync", m.settingBoolean("video_sync", true) ? 0 : 1, "video synchronization");
                VideoMessages bridge = new VideoMessages(dir, log);
                ParkedVideo park = new ParkedVideo(log);
                if (park.code < 0 || park.speedCode < 0) {
                    VideoMessages.disable(dir, log, "Park or speed getter unavailable");
                } else if (context == null || !VideoMessages.startEngine(context)) {
                    VideoMessages.disable(dir, log, "video engine unavailable");
                } else {
                    VideoUi.enabled = true;
                    park.start();
                    new ClusterSink(log, lanes[0].streams, 7134, "videoPlayback").start();
                    new VideoStreamSink(dir, log, 4, 7138).start();
                    new VideoStreamSink(dir, log, 5, 7139).start();
                    bridge.start();
                }
            }
            m.nativePatch(app, "libCarPlayCore.so");
            for (VsChannel ch : lanes) ch.start();
            if (trim.pending) projection.retryTrim(automatic, rear, wheel);
            // M4: the car's climate on CarPlay both ways (CarClimate reads it and sends the phone's changes)
            CarClimate.rearDefrost = m.settingBoolean("rear_defrost", true);
            CarClimate car = new CarClimate(state, lanes, log, dir, app.context, video);
            if (m.settingBoolean("carplay_no_climate_popup", false)) car.popupFeedback = climateFeedback;
            VsChannel.car = car;
            car.start();
            if (m.settingBoolean("volume_link", true)) {
                CarAudio audio = new CarAudio(state, lanes, log, dir);
                CarAudio.instance = audio;
                audio.listen(app.context);
                audio.start();
            }
            // the Ultra experiment: the virtual cluster's video goes here and is thrown away
            if (ultra) new ClusterSink(log, lanes[0].streams).start();
            // the iAPChannel experiment, stage A: the phone's iAP stream is decrypted and logged only
            if (iap) {
                IapBridge.out = log;
                IapBridge.loader = app.classLoader;
                new IapChannel(dir, log, iapBridge).start();
            }
            // the uiSync experiment: the theme's layout/palette channel, answered by UiSync
            // the car asks for no layout, so the phone keeps what was picked on its Themes page
            if (uiSync) new UiSyncChannel(dir, log, UiSync.layout("off"), lanes[0].streams).start();
        }
        m.hook(app.classLoader, "dipo.carplay.session_created", new MethodHook() {
            @Override protected void beforeHookedMethod(Param p) { projection.created(p.thisObject); }
        });
        m.hook(app.classLoader, "dipo.carplay.session_started", new MethodHook() {
            @Override
            protected void afterHookedMethod(Param p) {
                if (!projection.start(p.thisObject, m.settingBoolean("carplay_home_on_connect", true))) return;
                m.log("VIDEO CarPlay connected session=" + video.sessionId() + " startedAtMs=" + android.os.SystemClock.elapsedRealtime());
                m.log("MEDIA startup " + video.describe());
                copyLater();
                // test aid (setting adb_keepalive): CarPlay connecting takes the USB port from adb; the root
                // service (svc/helper.sh) switches it back a few seconds after this request
                try {
                    if (!mod.settingBoolean("wired_carplay", false) && mod.settingBoolean("adb_keepalive", false)) new java.io.FileOutputStream(new File(filesDir, ADB_REQUEST)).close();
                } catch (Throwable t) {
                    mod.log("adb keepalive request not written: " + t);
                }
                projection.scheduleHealthCheck(p.thisObject);
            }
        });
        m.hook(app.classLoader, "dipo.carplay.session_finalized", new MethodHook() {
            @Override
            protected void afterHookedMethod(Param p) {
                long ended = projection.finish(p.thisObject);
                if (ended == 0) return;
                m.log("VIDEO CarPlay disconnected session=" + ended + " endedAtMs=" + android.os.SystemClock.elapsedRealtime());
                copyLater();
            }
        });
        final boolean recovery = m.enabled() && m.settingBoolean("frame_recovery", true)
                && CarApi.ev6Target(CarApi.product()) && starts > 0 && lanes[0] != null;
        final android.os.Handler recoveryHandler = new android.os.Handler(android.os.Looper.getMainLooper());
        for (final String point : new String[] { "dipo.carplay.decode_failure", "dipo.carplay.force_key_frame", "dipo.carplay.screen_timeout" }) {
            try {
                m.hook(app.classLoader, point, new MethodHook() {
                    @Override
                    protected void beforeHookedMethod(Param p) {
                        try {
                            final long id = video.sessionId();
                            final Object receiver = p.thisObject;
                            if (!projection.owns(receiver, id)) return;
                            int code = point.endsWith("force_key_frame") ? -1 : point.endsWith("screen_timeout") ? 4
                                    : p.args.length == 1 && p.args[0] instanceof Integer ? (Integer) p.args[0] : -2;
                            ProjectionHealth.Attempt request = health.event(id, android.os.SystemClock.elapsedRealtime(), code);
                            // Even zero-delay requests run outside the receiver callback to avoid native re-entry.
                            if (request != null && recovery) recoveryHandler.postDelayed(() -> {
                                try {
                                    boolean visible = m.enabled() && video.carPlayVisible() && !VideoUi.borrowed();
                                    long now = android.os.SystemClock.elapsedRealtime();
                                    if (!health.take(request, now, visible)) return;
                                    if (!projection.owns(receiver, id)) return;
                                    Object result = hmgapi.hook.Points.call(app.classLoader, "dipo.carplay.force_key_frame", receiver);
                                    boolean ok = result instanceof Enum && "OK".equals(((Enum<?>) result).name());
                                    if (!ok) health.failure(id);
                                    else recoveryHandler.postDelayed(() -> {
                                        if (!projection.owns(receiver, id)) return;
                                        String resultLine = health.outcome(request, android.os.SystemClock.elapsedRealtime());
                                        if (resultLine != null) m.log(resultLine);
                                    }, ProjectionHealth.OBSERVE_MS);
                                    m.log("VIDEO frame request session=" + id + " code=" + code + " waitMs="
                                            + (now - request.at) + " accepted=" + ok);
                                } catch (Throwable unavailable) { health.failure(id); }
                                m.log("HEALTH " + health.report());
                            }, request.delayMs);
                            if (video.allowDiagnostic()) mod.log("VIDEO " + point + " code=" + code + " " + video.describe());
                        } catch (Throwable ignored) { /* Logging must never interrupt the stock decoder. */ }
                    }
                });
            } catch (Throwable t) { m.log("VIDEO observer unavailable " + point + ": " + t.getClass().getSimpleName()); }
        }
        // iAP the phone sends as iAPSendMessage commands: the wireless-carplay-aa mod hands those to iap2server
        // itself (feeding them here too doubled them); only DiPO's CarPlayService is taken from it
        try {
            m.hook(app.classLoader, "dipo.carplay.iap_message", new MethodHook() {
                @Override
                protected void beforeHookedMethod(Param p) {
                    IapBridge.carPlay = p.thisObject;
                }
            });
        } catch (Throwable t) {
            m.log("iAP message hook not installed: " + t);
        }
        // while the iAPChannel stream carries the link (LIVI's duplex tunnel), DiPO's iAPSendMessage copies of the
        // same packets (the wireless-carplay-aa mod's CarPlay channel) are dropped: the phone gets each packet once
        try {
            m.hook(app.classLoader, "dipo.carplay.native_iap_send", new MethodHook() {
                @Override
                protected void beforeHookedMethod(Param p) {
                    if (IapBridge.stream != null) {
                        p.setResult(0);
                        IapBridge.droppedLegacy((Integer) p.args[1]);
                    }
                }
            });
        } catch (Throwable t) {
            m.log("iAP send hook not installed: " + t);
        }
        m.log("M4 in " + app.processName + " (guard " + guard + ", " + starts + " recent start(s))");
    }

    static void clearExperiments(File dir, VsChannel.Log log) {
        for (String name : new String[] { "native-noplace", "native-noplace2", "ddp", "hubmap", "alt-off",
                "alt-w", "alt-h", "alt-fps", "main-fps", "clustermap", "zoom", "hub-111" }) {
            File file = new File(dir, "cpc-" + name);
            if (file.isFile() && !file.delete()) log.log("VEH stale setting retained: " + name);
        }
    }

    static boolean writeVspi(File dir, VsChannel.Log log) {
        File target = new File(dir, "cpc-vspi.bplist"), temporary = new File(dir, "cpc-vspi.bplist.tmp");
        try {
            byte[] bytes = new VehicleState(new VsChannel.Log() { public void log(String text) { } }).vspi();
            if (bytes.length <= 8 || bytes.length >= 512 * 1024) throw new java.io.IOException("invalid description length");
            java.io.FileOutputStream output = new java.io.FileOutputStream(temporary);
            try { output.write(bytes); output.getFD().sync(); } finally { output.close(); }
            if (!temporary.renameTo(target)) throw new java.io.IOException("description rename failed");
            log.log("VEH complete connection description written: " + bytes.length + " B");
            return true;
        } catch (Throwable t) {
            temporary.delete();
            log.log("VEH connection description unavailable: " + t.getClass().getSimpleName());
            return false;
        }
    }

    /** Serialize a replacement with the previous service's finalizer, even if it arrives late. */
    static final class Projection {
        private final VideoContext video;
        private final File dir;
        private final VsChannel[] lanes;
        private final VsChannel.Log log;
        private volatile Object current;

        boolean owns(Object receiver, long id) {
            return id != 0 && current == receiver && video.sessionId() == id;
        }

        Projection(VideoContext video, File dir, VsChannel[] lanes, VsChannel.Log log) {
            this.video = video;
            this.dir = dir;
            this.lanes = lanes;
            this.log = log;
        }

        private Runnable deferredTrim;

        void retryTrim(boolean automatic, boolean rear, boolean wheel) {
            Thread worker = new Thread(() -> {
                for (int attempt = 0; attempt < 10; attempt++) {
                    try { Thread.sleep(2000); } catch (InterruptedException stop) { return; }
                    // Never hold projection or session locks across Binder calls.
                    VehicleDescription.Trim next = CarClimate.inspectTrim(automatic, rear, wheel, log);
                    synchronized (this) {
                        synchronized (lanes[0].state) {
                            if (current != null || lanes[0].state[0] != null || lanes[0].connecting() || lanes[1].connecting()) {
                                deferredTrim = () -> retryTrim(automatic, rear, wheel);
                                log.log("CAR trim refresh deferred until disconnect");
                                return;
                            }
                            if (next.replace(() -> writeVspi(dir, log)) && !next.pending) return;
                        }
                    }
                }
                log.log("CAR trim retry window ended");
            }, "cp-trim");
            worker.setDaemon(true);
            worker.start();
        }

        private Object upcoming;

        synchronized void created(Object service) {
            if (service == null || service == current || service == upcoming) return;
            upcoming = service;
            Negotiation.marker(dir, 'C', log);
        }

        synchronized boolean start(Object service, boolean home) {
            if (service == null || current == service) return false;
            if (upcoming != null && upcoming != service) Negotiation.marker(dir, 'X', log);
            upcoming = null;
            if (current != null) {
                long ended = finish(current);
                log.log("VIDEO CarPlay replaced session=" + ended);
            }
            Negotiation.boundary(dir, true, log);
            current = service;
            IapBridge.carPlay = service;
            video.session(true);
            health.reset(video.sessionId());
            if (VideoUi.enabled) {
                if (VideoUi.install(service, service.getClass().getClassLoader())) {
                    VideoMessages.sessionChanged(video.sessionId());
                } else {
                    VideoMessages.disable(dir, log, "screen integration unavailable");
                }
            }
            if (media != null) media.started(service, home ? video::carPlayVisible : null);
            return true;
        }

        synchronized void scheduleHealthCheck(Object service) {
            if (service != current) return;
            final long id = video.sessionId();
            new Thread(() -> {
                try {
                    Thread.sleep(COPY_DELAY_MS);
                    if (!owns(service, id)) return;
                    log.log("VEH session=" + id + " " + CarPlayStart.links() + " SETUP " + Negotiation.describe(dir));
                    Thread.sleep(HEALTHY_MS - COPY_DELAY_MS);
                    healthy(service, id);
                    if (owns(service, id)) copyLater(0);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                }
            }, "cp-health").start();
        }

        synchronized void healthy(Object service, long id) {
            if (owns(service, id) && new File(dir, GUARD_FILE).delete())
                log.log("VEH crash guard cleared after healthy session=" + id);
        }

        synchronized long finish(Object service) {
            if (service != null && service == upcoming) {
                upcoming = null;
                Negotiation.marker(dir, 'X', log);
            }
            if (service == null || current != service) return 0;
            current = null;
            if (lanes[0] != null) lanes[0].endSession();
            ViewAreas.clear(dir);
            long ended = video.sessionId();
            log.log("VEH SETUP end session=" + ended + " " + Negotiation.describe(dir));
            Negotiation.boundary(dir, false, log);
            video.session(false);
            log.log("HEALTH " + health.report());
            health.reset(0);
            IapBridge.carPlay = null;
            VideoMessages.sessionChanged(0);
            VideoUi.detach(service);
            if (!clearVideoParameters(dir)) {
                VideoMessages.disable(dir, log, "session cleanup failed");
            }
            if (media != null) media.ended(service);
            new File(dir, ProjectionFeedback.CLIMATE).delete();
            if (CarAudio.instance != null) CarAudio.instance.projectionEnded();
            if (deferredTrim != null) {
                Runnable refresh = deferredTrim;
                deferredTrim = null;
                refresh.run();
            }
            return ended;
        }
    }

    /** Clear only the optional player's credentials. Vehicle-state lanes have separate keys. */
    static boolean clearVideoParameters(File dir) {
        boolean cleared = true;
        for (String name : new String[]{VideoMessages.TOKEN, VideoMessages.TOKEN + ".tmp", "cpc-video-proxy.bplist", "cpc-video-params.bplist", "cpc-vs-4.key", "cpc-vs-5.key"}) {
            File file = new File(dir, name);
            if (!file.delete() && file.exists()) cleared = false;
        }
        return cleared;
    }

    /** Called by the optional player through its narrow reflection bridge. */
    public static boolean videoAllowed() { return VideoUi.enabled && ParkedVideo.allowed(); }

    /** the CarPlay size setting, for the native /info hook (files/cpc-size, 50-100 %) */
    static void writeSize(File dir, String size) {
        File f = new File(dir, "cpc-size");
        try {
            int pct = Integer.parseInt(size.trim());
            if (pct < 50 || pct > 100) pct = 100;
            FileWriter w = new FileWriter(f);
            try {
                w.write(pct + "\n");
            } finally {
                w.close();
            }
            mod.log("CarPlay size " + pct + " %");
        } catch (Exception e) {
            f.delete();
            mod.log("CarPlay size: real size (" + e + ")");
        }
    }

    /** the dock position setting, for the native /info hook (files/cpc-dock: 0 auto, 1 bottom, 2 side) */
    static void writeDock(File dir, String dock) {
        File f = new File(dir, "cpc-dock");
        try {
            int edge = Integer.parseInt(dock.trim());
            if (edge < 0 || edge > 4) edge = 1;
            FileWriter w = new FileWriter(f);
            try {
                w.write(edge + "\n");
            } finally {
                w.close();
            }
            mod.log("CarPlay dock edge " + edge);
        } catch (Exception e) {
            f.delete();
            mod.log("CarPlay dock: bottom (" + e + ")");
        }
    }

    /** the receiver version experiment, for the native /info hook (files/cpc-version: 1 for 950.7.1) */
    static void writeVersion(File dir, String version) {
        File f = new File(dir, "cpc-version");
        if (!"950".equals(version.trim())) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write("1\n");
            } finally {
                w.close();
            }
            mod.log("CarPlay receiver version 950.7.1 in /info (experiment)");
        } catch (Exception e) {
            f.delete();
        }
    }

    /** an on/off experiment for the native /info hook: the file holds 1 while on */
    static void writeFlag(File dir, String name, boolean on, String what) {
        File f = new File(dir, name);
        if (!on) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write("1\n");
            } finally {
                w.close();
            }
            mod.log(what + " on (experiment)");
        } catch (Exception e) {
            f.delete();
        }
    }

    /** LIVI's /info feature bits that DiPO's lacks, without its audio ones (CARPLAY_AUDIO_FEATURES: bits 9, 11, 18, 20, 22, 26, 40) */
    static final long LIVI_NON_AUDIO = 0x205203a462L;
    /** all of LIVI's bits that DiPO's lacks, audio ones too */
    static final long LIVI_ALL = 0x615653aee2L & ~0x4104040280L;

    /** the /info feature bits experiment (files/cpc-feat, hex): livi_nonaudio, livi_all or bit_N; off deletes it */
    static void writeFeatures(File dir, String value) {
        File f = new File(dir, "cpc-feat");
        String v = value.trim();
        long bits = 0;
        if ("livi_nonaudio".equals(v)) bits = LIVI_NON_AUDIO;
        else if ("livi_all".equals(v)) bits = LIVI_ALL;
        else if (v.startsWith("bit_")) {
            try {
                int bit = Integer.parseInt(v.substring(4));
                if (bit >= 0 && bit < 63) bits = 1L << bit;
            } catch (NumberFormatException e) {
                bits = 0;
            }
        }
        if (bits == 0) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write(Long.toHexString(bits) + "\n");
            } finally {
                w.close();
            }
            mod.log("/info feature bits 0x" + Long.toHexString(bits) + " (" + v + ") on (experiment)");
        } catch (Exception e) {
            f.delete();
        }
    }

    /** a small number for the native hooks; 0 deletes the file */
    static void writeNumber(File dir, String name, int value, String what) {
        File f = new File(dir, name);
        if (value == 0) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write(value + "\n");
            } finally {
                w.close();
            }
            mod.log(what + " on (experiment)");
        } catch (Exception e) {
            f.delete();
        }
    }

    /** the Ultra experiment for the native hooks (files/cpc-ultra: 1 virtual cluster, 2 with the theme's display ids) */
    static void writeUltra(File dir, int mode) {
        File f = new File(dir, "cpc-ultra");
        if (mode == 0) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write(mode + "\n");
            } finally {
                w.close();
            }
            mod.log("CarPlay Ultra virtual cluster on" + (mode == 2 ? ", with the theme's display ids" : "") + " (experiment)");
        } catch (Exception e) {
            f.delete();
        }
    }

    /** the Apple widescreen view areas experiment (files/cpc-wide: 1 start whole, 2 start right) */
    static void writeWide(File dir, String value) {
        File f = new File(dir, "cpc-wide");
        String v = value.trim();
        if (!v.matches("[1-4]")) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write(v + "\n");
            } finally {
                w.close();
            }
            mod.log("VEH Apple view areas mode " + v);
        } catch (Exception e) {
            f.delete();
        }
    }

    /** the instrument panel experiment (files/cpc-nocluster: 1 off, 2 no showsInstruments, 3 no plugin) */
    static void writeCluster(File dir, Object value) {
        File f = new File(dir, "cpc-nocluster");
        String v = value == null ? "full" : String.valueOf(value);
        // an older version saved this setting as a toggle: false meant off
        int code = "off".equals(v) || "false".equals(v) ? 1 : "no_instruments".equals(v) ? 2 : "no_plugin".equals(v) ? 3
                : "plugin_main".equals(v) ? 4 : "plugin_stream".equals(v) ? 5 : 0;
        if (code == 0) {
            f.delete();
            return;
        }
        try {
            FileWriter w = new FileWriter(f);
            try {
                w.write(code + "\n");
            } finally {
                w.close();
            }
            mod.log("instrument panel: " + v + " (experiment)");
        } catch (Exception e) {
            f.delete();
        }
    }

    static void copyLater() { copyLater(COPY_DELAY_MS); }

    static synchronized void copyLater(final long delay) {
        if (busy) return;
        busy = true;
        new Thread("cp-climate") {
            @Override
            public void run() {
                try {
                    Thread.sleep(delay);
                    copy();
                } catch (Throwable t) {
                    mod.error("copying the CarPlay lines", t);
                } finally {
                    synchronized (CpClimate.class) {
                        busy = false;
                    }
                }
            }
        }.start();
    }

    /** DiPO's own TccCarPlay lines: an entry spans several lines that share one header */
    static synchronized void copy() throws Exception {
        Process p = Runtime.getRuntime().exec(new String[] { "logcat", "-d", "-v", "threadtime", "-s", "TccCarPlay:*" });
        List<String> lines = new ArrayList<String>();
        BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()));
        try {
            String l;
            while ((l = in.readLine()) != null) lines.add(l);
        } finally {
            in.close();
            p.destroy();
        }
        int sent = 0, entries = 0;
        boolean streams130 = false;
        for (int i = 0; i < lines.size() && sent < MAX_LINES; i++) {
            String l = lines.get(i);
            if (!marked(l)) continue;
            String head = header(l);
            if (head == null || !copied.add(head)) continue;
            entries++;
            for (int j = i; j < lines.size() && sent < MAX_LINES && head.equals(header(lines.get(j))); j++) {
                String body = lines.get(j).substring(head.length());
                if (body.contains("\"type\" : 130") || body.contains("stream type: 130")) streams130 = true;
                mod.log("CP " + body);
                sent++;
            }
        }
        if (entries > 0) {
            mod.log("CP copied " + entries + " entr" + (entries == 1 ? "y" : "ies") + ", " + sent + " line(s); type 130 streams "
                    + (streams130 ? "ASKED FOR" : "not seen"));
        }
    }

    static boolean marked(String l) {
        for (String m : MARKS) if (l.contains(m)) return true;
        return false;
    }

    /** "11-07 12:44:01.930  1363  1363 " from a threadtime line, or null */
    static String header(String l) {
        if (l.length() < 31 || l.charAt(2) != '-' || l.charAt(5) != ' ') return null;
        int k = 18;
        for (int f = 0; f < 2; f++) {
            while (k < l.length() && l.charAt(k) == ' ') k++;
            while (k < l.length() && Character.isDigit(l.charAt(k))) k++;
        }
        return k < l.length() ? l.substring(0, k + 1) : null;
    }
}
