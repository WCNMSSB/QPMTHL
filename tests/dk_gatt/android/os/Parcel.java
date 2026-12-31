package android.os;
public class Parcel {
    public int value;
    public String address;
    public Parcel(int v,String a) { value=v; address=a; }
    public void enforceInterface(String api) { assert api.equals("com.pvr.btperipheral.api.IPeripheral"); }
    public void writeNoException() {}
    public void writeInt(int v) { value=v; }
    public int readInt() { return value; }
    public String readString() { return address; }
}
