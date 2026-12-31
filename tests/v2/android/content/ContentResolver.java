package android.content;

import android.database.Cursor;
import android.net.Uri;

public class ContentResolver {
    public int reads, writes;
    public boolean deny;
    public ContentProvider service;
    public Cursor query(Uri uri,String[] projection,String where,String[] args,String order) {
        reads++;
        if (deny) throw new SecurityException();
        return service.query(uri,projection,where,args,order);
    }
    public int update(Uri uri,ContentValues values,String where,String[] args) {
        writes++;
        if (deny) throw new IllegalStateException();
        return service.update(uri,values,where,args);
    }
}
