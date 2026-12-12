package ioniq6.cpclimate;

import android.os.IBinder;
import android.os.Parcel;

final class OemBinder {
    static IBinder service(String name) throws Exception {
        return (IBinder) Class.forName("android.os.ServiceManager").getMethod("getService", String.class).invoke(null, name);
    }

    // AIDL represents scalar byte arguments as ints on the wire as well.
    static int exchange(String service, String iface, int code, boolean result, int... args) throws Exception {
        if (code < 0) throw new IllegalStateException("Unavailable on this firmware");
        IBinder binder = service(service);
        if (binder == null) throw new IllegalStateException("Vehicle service unavailable");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(iface);
            for (int a : args) data.writeInt(a);
            if (!binder.transact(code, data, reply, 0)) throw new IllegalStateException("Vehicle service refused request");
            reply.readException();
            return result ? reply.readInt() : 0;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
