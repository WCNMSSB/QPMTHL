package android.graphics;

public class Canvas {
    public Bitmap target;
    public float sx,sy;
    public Canvas(Bitmap bitmap) { assert bitmap!=null; target=bitmap; }
    public void setBitmap(Bitmap bitmap) { assert bitmap==null; target=bitmap; }
    public void scale(float x,float y) { sx=x; sy=y; }
}
