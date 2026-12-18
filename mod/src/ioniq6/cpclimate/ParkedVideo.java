package ioniq6.cpclimate;

import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;

/** Independent read-only Park and speed checks, even when the Vehicle page is off. */
final class ParkedVideo extends Thread {
    static final String SERVICE = "com.hkmc.micom.system", IFACE = "com.hkmc.micom.ISystemService";
    static volatile ParkedVideo instance;
    final ParkedState state = new ParkedState();
    final int code = CarApi.code(IFACE, "getGearPStatus", "()I");
    final int speedCode = CarApi.code(CarApi.hscanLoader(), CarApi.HSCAN, "getCarSpeed", "(B)F");
    final VsChannel.Log out;
    ParkedVideo(VsChannel.Log out) { super("cp-climate-video-park"); this.out = out; setDaemon(true); instance = this; }
    static boolean allowed() {
        ParkedVideo p = instance;
        return p != null && p.state.allowed(VideoMessages.session, SystemClock.elapsedRealtime());
    }
    @Override public void run() {
        String lastReason = "";
        if (speedCode < 0 || code < 0) out.log("VIDEO parked check unavailable, playback withheld");
        while (true) {
            long session = VideoMessages.session;
            int raw = -1;
            float speed = Float.NaN;
            long sampledAt = SystemClock.elapsedRealtime();
            try {
                IBinder service = CarClimate.service(SERVICE);
                if (code >= 0 && service != null) {
                    Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                    try {
                        data.writeInterfaceToken(IFACE);
                        if (!service.transact(code, data, reply, 0)) throw new IllegalStateException("Park getter rejected");
                        reply.readException();
                        if (reply.dataAvail() >= 4) raw = reply.readInt();
                    } finally { data.recycle(); reply.recycle(); }
                }
                if (raw == 1 && session != 0 && speedCode >= 0) {
                    IBinder hscan = OemBinder.service(CarApi.HSCAN_SERVICE);
                    if (hscan != null) {
                        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                        try {
                            data.writeInterfaceToken(CarApi.HSCAN);
                            data.writeByte((byte)0);
                            if (hscan.transact(speedCode, data, reply, 0)) {
                                reply.readException();
                                if (reply.dataAvail() >= 4) speed = reply.readFloat();
                            }
                        } finally { data.recycle(); reply.recycle(); }
                    }
                }
            } catch (Throwable unavailable) { /* Unknown feedback disables video. */ }
            // A slow binder reply must not make an old sample look newly fresh.
            state.sample(session, raw, speed, sampledAt);
            boolean negotiated = session != 0 && VideoMessages.negotiated();
            boolean now = negotiated && allowed();
            String reason = session == 0 ? "idle" : !negotiated ? "video not negotiated" : raw != 1 ? "Park unconfirmed"
                    : speed != 0 ? "zero speed unconfirmed" : now ? "Park and zero speed confirmed" : "sample expired";
            if (!reason.equals(lastReason)) { out.log("VIDEO eligibility " + reason); lastReason = reason; }
            if (!now && session != 0 && session == VideoMessages.session)
                VideoMessages.stopEngine("Fresh Park and zero speed required");
            try { Thread.sleep(500); } catch (InterruptedException done) { return; }
        }
    }
}
