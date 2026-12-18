package android.os;
public interface IBinder { boolean transact(int tx, Parcel data, Parcel reply, int flags); }
