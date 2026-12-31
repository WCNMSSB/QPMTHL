package android.content;

import android.database.Cursor;
import android.net.Uri;

public abstract class ContentProvider {
    private Context context;
    public void attach(Context app) { context=app; }
    public Context getContext() { return context; }
    public abstract Cursor query(Uri uri,String[] columns,String where,String[] args,String order);
    public abstract int update(Uri uri,ContentValues values,String where,String[] args);
}
