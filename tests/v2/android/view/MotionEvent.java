package android.view;

public class MotionEvent {
    public int action,source;
    public long down,time;
    public float x,y;
    public boolean recycled;
    public static MotionEvent obtain(long down,long now,int action,float x,float y,int meta) {
        assert meta==0 && down>0 && down<=now;
        MotionEvent e=new MotionEvent();
        e.action=action; e.down=down; e.time=now; e.x=x; e.y=y;
        return e;
    }
    public void setSource(int type) { source=type; }
    public void recycle() { assert !recycled; recycled=true; }
}
