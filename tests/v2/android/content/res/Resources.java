package android.content.res;

public class Resources {
    public boolean missing;
    public String getString(int id) {
        if (id==0x7f100148) return "floor";
        if (id==0x7f100149) return "floor or height";
        throw new AssertionError(id);
    }
    public int getDimensionPixelOffset(int id) {
        assert id==0x7f070457;
        if (missing) throw new IllegalStateException("unavailable OSUI resources");
        return 87;
    }
}
