package android.database;

public class ContentObserver {
    public int changes;
    public void dispatchChange(boolean self,android.net.Uri uri) {
        assert !self && uri==null;
        changes++;
    }
}
