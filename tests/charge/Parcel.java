package android.os;
public class Parcel {
    public static Parcel obtain(){ return new Parcel(); }
    public void writeInt(int n) {}
    public void writeInterfaceToken(String s) {}
    public void readException() {}
    public void recycle() {}
}
