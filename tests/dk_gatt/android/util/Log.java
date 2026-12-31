package android.util;

public class Log {
    public static int e(String tag,String message,Throwable cause) { return i(tag,message); }
    private static final StringBuilder messages = new StringBuilder();
    public static String take() {
        String result = messages.toString();
        messages.setLength(0);
        return result;
    }
    public static int i(String tag, String message) {
        messages.append(message).append('\n');
        System.out.println("[mock] " + tag + " " + message);
        return 1;
    }
    public static int w(String tag, String message) { return i(tag, message); }
}
