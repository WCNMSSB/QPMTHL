package android.graphics;

public class Bitmap {
    public enum Config { ARGB_8888 }
    public int width,height,clears,draws;
    public static Bitmap createBitmap(int w,int h,Config config) {
        assert w>0 && h>0 && config==Config.ARGB_8888;
        Bitmap b=new Bitmap();
        b.width=w; b.height=h;
        return b;
    }
    public void eraseColor(int color) { assert !recycled && color==0; ++clears; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    private boolean recycled;
    public void recycle() { recycled=true; }
    public boolean isRecycled() { return recycled; }
}
