package android.graphics.drawable;

import android.graphics.Bitmap;
import android.content.res.Resources;

public class BitmapDrawable extends Drawable {
    public final Bitmap bitmap;
    public BitmapDrawable(Resources resources,Bitmap source) {
        super(0);
        assert !source.isRecycled();
        bitmap=source;
    }
}
