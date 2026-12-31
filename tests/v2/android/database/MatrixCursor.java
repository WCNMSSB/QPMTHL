package android.database;

public class MatrixCursor implements Cursor {
    public static int opened;
    private final String key;
    private boolean positioned,closed;
    private Integer number;
    public MatrixCursor(String[] columns,int capacity) {
        assert columns.length==1 && capacity==1;
        key=columns[0];
        opened++;
    }
    public void addRow(Object[] row) {
        assert number==null && row.length==1;
        number=(Integer)row[0];
    }
    public boolean moveToFirst() { return positioned=number!=null; }
    public int getInt(int index) { assert !closed && positioned && index==0; return number; }
    public int getColumnIndexOrThrow(String name) { assert key.equals(name); return 0; }
    public void close() { assert !closed; closed=true; opened--; }
}
