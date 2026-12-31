package android.view;

import android.content.Context;
import android.widget.TextView;

public class LayoutInflater {
    public static boolean missing;
    public static LayoutInflater from(Context ctx) { return new LayoutInflater(); }
    public View inflate(int id,ViewGroup parent) {
        assert id==0x7f0c00d0 && parent==null;
        if (missing) throw new NoClassDefFoundError("missing OSUI view");
        return new TextView();
    }
}
