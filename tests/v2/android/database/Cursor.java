package android.database;

public interface Cursor extends java.io.Closeable {
    boolean moveToFirst();
    int getInt(int index);
    int getColumnIndexOrThrow(String key);
    void close();
}
