package android.app;
public class Notification {
    public static class Builder {
        public Builder(android.content.Context ctx,String channel) {}
        public Builder setSmallIcon(int icon) { assert icon==19;return this; }
        public Builder setContentTitle(CharSequence title) { return this; }
        public Builder setContentText(CharSequence text) { return this; }
        public Builder setContentIntent(PendingIntent intent) { return this; }
        public Builder setOngoing(boolean value) { return this; }
        public Builder setOnlyAlertOnce(boolean value) { return this; }
        public Notification build() { return new Notification(); }
    }
}
