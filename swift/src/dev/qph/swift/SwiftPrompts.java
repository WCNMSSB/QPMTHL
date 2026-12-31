package dev.qph.swift;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

/** App-local replacement for the missing PICO VR Display toast service. */
final class SwiftPrompts {
    // Same resource table and IDs as PvrSwift 2.0.5's OSUI toast (m5.b).
    private static final int OSUI_TRANSIENT_NOTIFICATION = 0x7f0c00d0;
    private static final int OSUI_TOAST_Y_OFFSET = 0x7f070457;

    static void show(Context context, String message, int iconId, Bitmap bitmap) {
        if (context == null || message == null || message.trim().isEmpty()) return;
        // Status callbacks can arrive on a Binder thread in :service.
        new Handler(Looper.getMainLooper()).post(() -> render(context, message, iconId, bitmap));
    }

    @SuppressWarnings("deprecation") // PvrSwift targets API 29 and supplies its own OSUI layout.
    private static void render(Context context, String message, int iconId, Bitmap bitmap) {
        try {
            View layout = LayoutInflater.from(context).inflate(OSUI_TRANSIENT_NOTIFICATION, null);
            TextView text = layout.findViewById(android.R.id.message);
            text.setText(message);
            if (bitmap != null || iconId != 0) {
                try {
                    Drawable icon = bitmap != null && !bitmap.isRecycled()
                            ? new BitmapDrawable(context.getResources(), bitmap)
                            : (iconId == 0 ? null : context.getDrawable(iconId));
                    if (icon != null) {
                        text.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, null, null, null);
                    }
                } catch (RuntimeException badIcon) {
                    Log.w(Platform.TAG, "Swift prompt icon unavailable");
                }
            }
            Toast toast = new Toast(context);
            toast.setView(layout);
            toast.setDuration(Toast.LENGTH_LONG);
            toast.setGravity(toast.getGravity(), toast.getXOffset(),
                    context.getResources().getDimensionPixelOffset(OSUI_TOAST_Y_OFFSET));
            toast.show();
        } catch (RuntimeException | LinkageError missingUi) {
            // Never start a different app, launch an Activity or request overlay permission.
            Log.w(Platform.TAG, "Swift prompt using Android text fallback");
            try {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show();
            } catch (RuntimeException | LinkageError unavailable) {
                Log.w(Platform.TAG, "Swift prompt unavailable");
            }
        }
    }

    private SwiftPrompts() {}
}
