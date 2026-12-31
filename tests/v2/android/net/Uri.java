package android.net;

public final class Uri {
    private final String text;
    private Uri(String value) { text=value; }
    public static Uri parse(String value) { return new Uri(value); }
    @Override public boolean equals(Object other) { return other instanceof Uri && text.equals(other.toString()); }
    @Override public int hashCode() { return text.hashCode(); }
    @Override public String toString() { return text; }
}
