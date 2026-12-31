package android.widget;

import android.graphics.drawable.Drawable;

public class TextView extends android.view.View {
    public CharSequence text;
    public CharSequence getText() { return text; }
    public android.content.res.Resources getResources() { return new android.content.res.Resources(); }
    public Drawable icon;
    public void setText(CharSequence text) { this.text=text; }
    public void setCompoundDrawablesRelativeWithIntrinsicBounds(Drawable start,Drawable top,
                                                                Drawable end,Drawable bottom) {
        assert top==null && end==null && bottom==null;
        icon=start;
    }
}
