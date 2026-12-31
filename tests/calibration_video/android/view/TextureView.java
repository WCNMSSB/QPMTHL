package android.view;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
public class TextureView extends View {
    public boolean available=true,copy=true,fails,throwsMemory,untouched;
    public int frame=17,copies,hardwareDraws;
    public Bitmap last;
    public TextureView(Context c) { super(c); }
    public boolean isAvailable() { return available; }
    public Bitmap getBitmap(Bitmap dst) {
        ++copies;
        if (fails) throw new IllegalStateException();
        if (throwsMemory) throw new OutOfMemoryError();
        if (!copy) return null;
        if (!untouched) dst.frame=frame;
        last=dst;
        return dst;
    }
    @Override protected void onDraw(Canvas c) { if (c.hardware) ++hardwareDraws; }
}
