package android.app;
public class PendingIntent {
    public static PendingIntent getActivity(android.content.Context c,int request,android.content.Intent i,int flags) {
        assert flags==0x04000000 && i.target.getClassName().equals("com.pvr.swift.MainActivity");
        return new PendingIntent();
    }
}
