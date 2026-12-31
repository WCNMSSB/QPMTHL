package android.graphics;
import java.util.ArrayList;
public class Canvas {
    public static final class Mark {
        public final int frame;
        public final float x,y,alpha,left,top,right,bottom;
        Mark(int value,Canvas c) {
            frame=value;x=c.x;y=c.y;alpha=c.alpha;
            left=c.left;top=c.top;right=c.right;bottom=c.bottom;
        }
    }
    public float x,y,sx=1,sy=1,alpha=1;
    public float left=-100000,top=-100000,right=100000,bottom=100000;
    public final boolean hardware;
    public final ArrayList<Mark> marks=new ArrayList<>();
    public Canvas(boolean value) { hardware=value; }
    public boolean isHardwareAccelerated() { return hardware; }
    public float[] save() { return new float[]{x,y,sx,sy,alpha,left,top,right,bottom}; }
    public void restore(float[] s) {
        x=s[0];y=s[1];sx=s[2];sy=s[3];alpha=s[4];left=s[5];top=s[6];right=s[7];bottom=s[8];
    }
    public void translate(float dx,float dy) { x+=sx*dx;y+=sy*dy; }
    public void scale(float dx,float dy) { sx*=dx;sy*=dy; }
    public void clip(Rect clip) {
        left=Math.max(left,x+sx*clip.left);top=Math.max(top,y+sy*clip.top);
        right=Math.min(right,x+sx*clip.right);bottom=Math.min(bottom,y+sy*clip.bottom);
    }
    public void mark(int frame) { marks.add(new Mark(frame,this)); }
    public void drawBitmap(Bitmap bitmap,float x,float y,Paint paint) {
        assert !hardware && !bitmap.recycled && x==0 && y==0;
        mark(bitmap.frame);
    }
}
