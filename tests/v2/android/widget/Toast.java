package android.widget;

import android.content.Context;
import android.view.View;

public class Toast {
    public static Toast last;
    public static boolean denied;
    public static int attempts;
    public TextView content;
    public CharSequence fallback;
    public int y;
    public Toast(Context ctx) {}
    public void setView(View view) { content=(TextView)view; }
    public void setDuration(int duration) { assert duration==1; }
    public int getGravity() { return 81; }
    public int getXOffset() { return 0; }
    public void setGravity(int gravity,int x,int offset) {
        assert gravity==81 && x==0;
        y=offset;
    }
    public void show() {
        attempts++;
        if (denied) throw new SecurityException("display denied");
        last=this;
    }
    public static Toast makeText(Context ctx,CharSequence text,int duration) {
        assert duration==1;
        Toast toast=new Toast(ctx);
        toast.fallback=text;
        return toast;
    }
}
