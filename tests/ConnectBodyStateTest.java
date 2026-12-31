package dev.qph.connect;

import android.util.Log;

/** A missing or old native library must not terminate the VR activity. */
public final class ConnectBodyStateTest {
    public static void main(String[] args) {
        BodyState.publish(new int[]{7});
        assert Log.take().contains("DK state bridge unavailable");
        BodyState.publish(null);
        assert BodyState.head(1)==null;
        assert Log.take().isEmpty();
        System.out.println("PASS Connect Java status bridge fails closed on missing library or JNI entry");
    }
}
