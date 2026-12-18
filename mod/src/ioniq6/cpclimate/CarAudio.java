package ioniq6.cpclimate;

import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;

/**
 * The car's volume and CarPlay's volume as one thing, both ways (setting volume_link).
 *
 * CarPlay's Volume page (the audio settings accessory in LIVI's description) has a level 0-100 for media,
 * navigation, phone and Siri, and a mute switch. The head unit keeps a level 0-45 per sound stream in
 * MicomAudioService (service com.hkmc.micom.audiosetup); its volume knob and the steering wheel buttons change
 * the stream that is playing (DiPOMUSIC, 14, while CarPlay plays music). Stock DiPO tells the phone none of it.
 *
 * - Car to phone: the four levels are read five times a second while CarPlay is connected and told to the phone.
 *   Read, not listened for: the service's listener has 79 callbacks answered inside system_server, and a
 *   listener answered wrongly has boot-looped this car before (see CarClimate.Body).
 * - Phone to car: a level the phone writes becomes setVolume(stream, level, 0) (tested from adb on 2026-11-10:
 *   stream 14, 8 to 9 and back; flag 0 shows no volume panel). Only after this session has shown the phone the
 *   car's own level: the description's first value is 50, which would be level 22.
 * - Mute: the phone's switch is muteAV()/unMuteAV() (the micom's AV mute). The car's own mute (getUserMuteState)
 *   shows as on too.
 * Every call is found by name and descriptor; a firmware without one leaves that part out.
 */
final class CarAudio extends Thread {
    static final String SERVICE = CarApi.AUDIO_SERVICE, IFACE = CarApi.AUDIO;
    static final long PERIOD_MS = 200;
    /** the head unit's volume steps (MicomAudioService logs "MaxVolume : 45") */
    static final int MAX_LEVEL = 45;
    /** CarPlay's volume value, then the car's stream: media DiPOMUSIC, navigation DiPOALT, phone DiPOCALL, Siri DiPOSIRI */
    static final long[][] LINKS = { { VehicleState.VOLUME, 14 }, { 2311, 13 }, { 2314, 11 }, { 2321, 12 } };

    static volatile CarAudio instance;
    /** sent to DiPO by VolumeKeys (system_server) right after a volume or mute key: read the levels now */
    static final String ACTION_CHANGED = "ioniq6.cpclimate.VOLUME_CHANGED";
    private final Object wake = new Object();
    private boolean woken;

    /** reads the car's levels now instead of at the next turn (the volume keys were used) */
    void readNow() {
        synchronized (wake) {
            woken = true;
            wake.notifyAll();
        }
    }

    /** listens for VolumeKeys' word that a key changed the volume, so CarPlay's slider moves at once */
    void listen(android.content.Context context) {
        if (context == null) return;
        try {
            context.registerReceiver(new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context c, android.content.Intent i) {
                    readNow();
                }
            }, new android.content.IntentFilter(ACTION_CHANGED));
        } catch (Throwable t) {
            out.log("AUDIO no word from the volume keys (the levels are still read " + (1000 / PERIOD_MS) + " times a second): " + t);
        }
    }

    final int txGet = CarApi.code(IFACE, "getVolume", "(II)I"), txSet = CarApi.code(IFACE, "setVolume", "(III)V");
    final int txMute = CarApi.code(IFACE, "muteAV", "()V"), txUnmute = CarApi.code(IFACE, "unMuteAV", "()V");
    final int txUserMute = CarApi.code(IFACE, "getUserMuteState", "()Z");
    final int txCurrent = CarApi.code(IFACE, "getCurStreamType", "()I");
    /**
     * The stream CarPlay's first (media) level stands for: the one the car's knob moves now, if it has a level
     * (a call, Siri, the radio), else CarPlay's music. On the car, 2026-11-10: with CarPlay silent the current
     * stream was 33, which has no level (getVolume -1), and the knob's level is not DiPOMUSIC's.
     */
    private final VehicleState[] state;
    private final VsChannel[] lanes;
    private final VsChannel.Log out;
    private final File panelLease;
    private long lastLease;
    private volatile Readback shown;
    private volatile VehicleState muteOwner;
    private final ArrayBlockingQueue<AudioWrite> sends = new ArrayBlockingQueue<AudioWrite>(32);
    private int failures;

    static final class AudioWrite {
        final VehicleState owner;
        final long iid;
        final int stream, level;
        final long queuedAt = System.nanoTime();
        AudioWrite(VehicleState owner, long iid, int stream, int level) {
            this.owner = owner;
            this.iid = iid;
            this.stream = stream;
            this.level = level;
        }

        boolean matches(VehicleState current, int currentMain) {
            return owner == current && (iid != VehicleState.VOLUME || stream == currentMain);
        }
    }

    private static final class Readback {
        final VehicleState owner;
        final int main;
        final long at;
        final Map<Long, Object> values;
        Readback(VehicleState owner, int main, long at, Map<Long, Object> values) {
            this.owner = owner;
            this.main = main;
            this.at = at;
            this.values = values;
        }

        boolean allows(VehicleState requester, long iid) {
            return owner == requester && ProjectionFeedback.ready(SystemClock.elapsedRealtime(), at) && values.containsKey(iid);
        }
    }

    CarAudio(VehicleState[] state, VsChannel[] lanes, VsChannel.Log out, File dir) {
        super("cp-climate-audio");
        this.state = state;
        this.lanes = lanes;
        this.out = out;
        panelLease = new File(dir, ProjectionFeedback.VOLUME);
        panelLease.delete();
        setDaemon(true);
    }

    /** a level 0-45 as CarPlay's 0-100 */
    static long percent(int level) {
        return Math.round(Math.max(0, Math.min(MAX_LEVEL, level)) * 100.0 / MAX_LEVEL);
    }

    /** CarPlay's 0-100 as a level 0-45 */
    static int level(long percent) {
        return (int) Math.round(Math.max(0, Math.min(100, percent)) * MAX_LEVEL / 100.0);
    }

    /**
     * What the phone wrote, from VehicleState's thread: volume levels and mute are queued for the car. True if
     * any of the values was one of this class's (CarClimate then doesn't report it as unknown).
     */
    boolean phoneWrote(VehicleState owner, Map<Long, Object> written) {
        boolean mine = false;
        Readback readback = shown;
        for (int i = 0; i < LINKS.length; i++) {
            Object v = written.get(LINKS[i][0]);
            if (v == null) continue;
            mine = true;
            Long pct = OpackCodec.asLong(v);
            if (pct == null || txSet < 0) continue;
            long iid = LINKS[i][0];
            if (readback == null || !readback.allows(owner, iid) || !VsChannel.live(state, owner)) {
                out.log("AUDIO volume withheld: current feedback unavailable");
                continue;
            }
            enqueue(new AudioWrite(owner, iid, iid == VehicleState.VOLUME ? readback.main : (int) LINKS[i][1], level(pct)));
        }
        Object m = written.get(VehicleState.MUTE);
        if (m instanceof Boolean) {
            mine = true;
            if (readback != null && txMute >= 0 && txUnmute >= 0
                    && readback.allows(owner, VehicleState.MUTE) && VsChannel.live(state, owner))
                enqueue(new AudioWrite(owner, VehicleState.MUTE, -1, (Boolean) m ? 1 : 0));
        }
        return mine;
    }

    private void enqueue(AudioWrite write) {
        synchronized (sends) {
            for (AudioWrite pending : sends) {
                if (pending.owner != write.owner || pending.iid == write.iid) sends.remove(pending);
            }
            if (!sends.offer(write)) out.log("AUDIO write withheld: queue full");
        }
    }

    synchronized void projectionEnded() {
        shown = null;
        muteOwner = null;
        sends.clear();
        panelLease.delete();
        lastLease = 0;
    }

    private synchronized void publish(VehicleState owner, int main, Map<Long, Object> fresh, boolean panelReady) throws Exception {
        if (!VsChannel.live(state, owner)) return;
        long now = SystemClock.elapsedRealtime();
        shown = new Readback(owner, main, now, fresh);
        if (!panelReady) {
            panelLease.delete();
            lastLease = 0;
        } else if (lastLease == 0 || now - lastLease >= 500) {
            ProjectionFeedback.publish(panelLease, now);
            lastLease = now;
        }
    }

    private void startSender() {
        Thread t = new Thread("cp-climate-audio-send") {
            @Override
            public void run() {
                while (true) {
                    AudioWrite write;
                    try {
                        write = sends.take();
                    } catch (InterruptedException e) {
                        return;
                    }
                    try {
                        Readback readback = shown;
                        if (readback == null || !readback.allows(write.owner, write.iid)
                                || !write.matches(VsChannel.current(state), readback.main)) continue;
                        if (write.iid == VehicleState.VOLUME && write.stream != currentMainStream()) continue;
                        if (write.iid == VehicleState.MUTE) {
                            if (callOwned(write, write.level == 1 ? txMute : txUnmute)) {
                                muteOwner = write.level == 1 ? write.owner : null;
                                out.log("AUDIO " + (write.level == 1 ? "muted" : "un-muted") + " for the phone");
                            }
                        } else if (callOwned(write, txSet, write.stream, write.level, 0)) {
                            out.log("AUDIO stream " + write.stream + " set to " + write.level + " for the phone");
                        }
                    } catch (Throwable t) {
                        out.log("AUDIO not sent: " + t);
                    }
                }
            }
        };
        t.setDaemon(true);
        t.start();
    }

    @Override
    public void run() {
        if (txGet < 0) {
            out.log("AUDIO volume link left out: this firmware has no getVolume(int, int)");
            return;
        }
        out.log("AUDIO volume link: calls " + txGet + "," + txSet + "," + txMute + "," + txUnmute + "," + txUserMute
                + (txGet == 8 && txSet == 7 && txMute == 106 && txUnmute == 107 && txUserMute == 73 ? " (as the Ioniq 6's)" : " (not the Ioniq 6's)"));
        startSender();
        String last = null;
        while (true) {
            try {
                synchronized (wake) {
                    if (!woken) wake.wait(PERIOD_MS);
                    woken = false;
                }
                VehicleState vs = VsChannel.current(state);
                if (vs == null || !(lanes[0].isOpen() || lanes[1].isOpen())) continue;
                Map<Long, Object> fresh = new LinkedHashMap<Long, Object>();
                StringBuilder seen = new StringBuilder();
                int main = currentMainStream();
                seen.append("main=").append(main).append(' ');
                for (long[] link : LINKS) {
                    int level = call(txGet, link[0] == VehicleState.VOLUME ? main : (int) link[1], 0);
                    if (level < 0 || level > MAX_LEVEL) continue;   // a stream this car doesn't have, or another scale
                    fresh.put(link[0], percent(level));
                    seen.append(link[1]).append('=').append(level).append(' ');
                }
                if (txUserMute >= 0) {
                    boolean mute = muteOwner == vs || call(txUserMute) != 0;
                    fresh.put(VehicleState.MUTE, mute);
                    seen.append("mute=").append(mute);
                }
                if (!seen.toString().equals(last)) {
                    last = seen.toString();
                    out.log("AUDIO " + last);
                }
                if (lanes[1].deliver(vs, vs.fromCar(fresh)))
                    publish(vs, main, fresh, fresh.containsKey(VehicleState.VOLUME) && vs.follows(VehicleState.VOLUME));
                failures = 0;
            } catch (InterruptedException e) {
                return;
            } catch (Throwable t) {
                if (failures++ < 5) out.log("AUDIO read failed: " + t);
            }
        }
    }

    private int currentMainStream() throws Exception {
        int current = txCurrent < 0 ? -1 : call(txCurrent);
        int level = current > 0 ? call(txGet, current, 0) : -1;
        return level >= 0 && level <= MAX_LEVEL ? current : 14;
    }

    private boolean callOwned(AudioWrite write, int code, int... args) throws Exception {
        return transact(write, code, args) != null;
    }

    /** a call taking ints and answering an int, a boolean or nothing (0) */
    private int call(int code, int... args) throws Exception {
        return transact(null, code, args);
    }

    private Integer transact(AudioWrite write, int code, int... args) throws Exception {
        if (code < 0) throw new IllegalStateException("this firmware has no such call");
        IBinder b = CarClimate.service(SERVICE);
        if (b == null) throw new IllegalStateException("no " + SERVICE);
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(IFACE);
            for (int a : args) data.writeInt(a);
            if (write != null) {
                Readback feedback = shown;
                if (!VsChannel.live(state, write.owner) || !SessionCommandQueue.fresh(write.queuedAt, System.nanoTime())
                        || feedback == null || !feedback.allows(write.owner, write.iid)
                        || !write.matches(write.owner, feedback.main)) return null;
            }
            if (!b.transact(code, data, reply, 0)) throw new IllegalStateException("audio service rejected transaction");
            reply.readException();
            return reply.dataAvail() >= 4 ? reply.readInt() : 0;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
