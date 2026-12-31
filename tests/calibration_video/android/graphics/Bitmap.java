package android.graphics;
public class Bitmap {
    public enum Config { ARGB_8888 }
    public final int width,height;
    public int frame;
    public boolean recycled;
    public static int allocations,releases;
    private Bitmap(int w,int h) { width=w;height=h; }
    public static Bitmap createBitmap(int w,int h,Config config) {
        assert w>0 && h>0 && config==Config.ARGB_8888;
        ++allocations;
        return new Bitmap(w,h);
    }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public boolean isRecycled() { return recycled; }
    public void eraseColor(int color) { assert !recycled && color==0;frame=0; }
    public void recycle() { assert !recycled;recycled=true;++releases; }
}
