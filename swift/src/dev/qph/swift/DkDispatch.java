package dev.qph.swift;

import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;

/** Same main looper, no extra queue. Message.when is the due time in uptime
 * milliseconds. It cannot measure time spent in the peripheral or controller.
 */
final class DkDispatch extends Handler {
    private long delayMs = -1;

    DkDispatch() { super(Looper.getMainLooper()); }

    @Override public void dispatchMessage(Message message) {
        long old = delayMs;
        long due = message.getWhen();
        long now = SystemClock.uptimeMillis();
        delayMs = due > 0 && now >= due ? now - due : -1;
        try {
            super.dispatchMessage(message);
        } finally {
            delayMs = old;
        }
    }

    long delayMs() { return delayMs; }
}
