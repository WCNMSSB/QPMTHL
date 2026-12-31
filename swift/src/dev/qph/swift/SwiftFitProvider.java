package dev.qph.swift;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ProviderInfo;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.util.Log;
import java.io.IOException;

/**
 * Swift 2.0.5 uses the spelling "fit_heath_data" and passes the requested
 * columns as selectionArgs. Only the Stature operation belongs to this port.
 * Android dispatches queries from :avatar and :service to the app's own UID.
 */
public final class SwiftFitProvider extends ContentProvider {
    static final String AUTHORITY = "com.pvr.swift.fit";
    static final String STATURE = "Stature";
    static final String FINISHED = "external_settings_activity_finish_broadcast_action";
    static final Uri DATA = Uri.parse("content://" + AUTHORITY + "/fit_heath_data");

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return null; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String where, String[] args) { return 0; }

    private static boolean requested(String[] fields) {
        return fields != null && fields.length == 1 && STATURE.equals(fields[0]);
    }

    @Override public Cursor query(Uri uri, String[] projection, String where, String[] args, String order) {
        if (!DATA.equals(uri) || where != null || order != null || !requested(args)
                || (projection != null && !requested(projection))) return null;
        MatrixCursor rows = new MatrixCursor(new String[]{STATURE}, 1);
        rows.addRow(new Object[]{readPrivate(getContext())});
        return rows;
    }

    @Override public int update(Uri uri, ContentValues values, String where, String[] args) {
        if (!DATA.equals(uri) || where != null || args != null || values == null || values.size() != 1)
            return 0;
        Object cm = values.get(STATURE);
        return cm instanceof Integer && writePrivate(getContext(), (Integer)cm) ? 1 : 0;
    }

    private static boolean registered(Context context) {
        // A live APK mount may predate the new manifest. Keep using the same
        // private option file in that case and never query an unrelated provider.
        ProviderInfo provider = context.getPackageManager().resolveContentProvider(AUTHORITY, 0);
        return provider != null && context.getPackageName().equals(provider.packageName)
                && SwiftFitProvider.class.getName().equals(provider.name)
                && !provider.exported && !provider.grantUriPermissions;
    }

    private static int readPrivate(Context context) {
        if (context == null) return 0;
        try {
            return new SwiftSettings(context.getNoBackupFilesDir()).height();
        } catch (IOException | RuntimeException error) {
            Log.w(Platform.TAG, "Height setting unavailable");
            return 0;
        }
    }

    private static boolean writePrivate(Context context, int cm) {
        if (context == null) return false;
        try {
            if (!new SwiftSettings(context.getNoBackupFilesDir()).saveHeight(cm)) return false;
        } catch (IOException | RuntimeException error) {
            Log.w(Platform.TAG, "Height setting could not be saved");
            return false;
        }
        // The original SwiftMainFragment re-reads Stature after this event.
        // No profile data is carried in the Intent or written to the log.
        try {
            context.sendBroadcast(new Intent(FINISHED).setPackage(context.getPackageName()));
        } catch (RuntimeException unavailable) {
            Log.w(Platform.TAG, "Height will refresh on resume");
        }
        return true;
    }

    static int read(Context context) {
        if (context == null) return 0;
        try {
            if (registered(context)) {
                try (Cursor row = context.getContentResolver().query(DATA, null, null,
                        new String[]{STATURE}, null)) {
                    if (row != null && row.moveToFirst()) {
                        int cm = row.getInt(row.getColumnIndexOrThrow(STATURE));
                        if (cm == 0 || (cm >= 100 && cm <= 250)) return cm;
                    }
                }
            }
        } catch (RuntimeException unavailable) {
            Log.w(Platform.TAG, "Using local height storage");
        }
        return readPrivate(context);
    }

    static int confirm(Context context, String value) {
        int cm = SwiftSettings.centimeters(value);
        if (context == null || cm == 0) return 0;
        try {
            if (registered(context)) {
                ContentValues values = new ContentValues(1);
                values.put(STATURE, cm);
                return context.getContentResolver().update(DATA, values, null, null) == 1 ? cm : 0;
            }
        } catch (RuntimeException unavailable) {
            // Do not repeat an update whose result is unknown.
            Log.w(Platform.TAG, "Height service unavailable");
            return 0;
        }
        return writePrivate(context, cm) ? cm : 0;
    }
}
