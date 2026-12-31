package dev.qph.swift;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * PvrSwift 2.0.5 UI settings, shared by the main, :service and :avatar processes.
 * Each option has its own file. Atomic rename publishes one complete change
 * without a process-local preferences cache or read-modify-write of other keys.
 * No hardware, connection or calibration state is persisted here.
 */
final class SwiftSettings {
    // Local page preference only. Never write persist.pxr.tracking.swiftVersion.
    static final String HOME = "qph_home_version";
    static final String WEAR = "sys_tracking_tracker_wear_mode";
    static final String WAIST = "sys_tracking_tracker_waist_position";
    static final String LIMIT = "com.pvr.swift.upper.limit";
    static final String INDEPENDENT = "sys_tracking_enable_standalone_mode_tracker";
    static final String GESTURE = "sys_tracking_enable_gesture_enhancement";
    static final String DISABLE_STILLNESS = "sys_tracking_disable_tracker_stillness_detection";

    private final Path directory;
    // The user-confirmed height is private to the Fit provider. It is never
    // exposed through the SDK's generic configuration getter/setter.
    private static final String STATURE = "fit_stature_cm";

    SwiftSettings(File privateDir) {
        directory = privateDir.toPath().resolve("qph-swift-options");
    }

    private static boolean valid(String key, String value) {
        if (key == null || value == null || value.length() != 1) return false;
        switch (key) {
            case HOME: return value.equals("1") || value.equals("2");
            case LIMIT: return value.equals("2") || value.equals("5");
            case WEAR: return value.charAt(0) >= '0' && value.charAt(0) <= '6';
            case WAIST:
            case INDEPENDENT:
            case GESTURE:
            case DISABLE_STILLNESS: return value.equals("0") || value.equals("1");
            default: return false;
        }
    }

    static String fallback(String key) {
        // Some original callers use equals() on the result. The tracking-mode
        // query instead parses an integer only if the service supplied one.
        if (LIMIT.equals(key) || HOME.equals(key)) return "2";
        if (valid(key, "0") || "sys_tracking_hand_enable".equals(key)) return "0";
        return null;
    }

    String read(String key) throws IOException {
        String initial = fallback(key);
        if (!valid(key, initial)) return initial;
        try {
            byte[] bytes = Files.readAllBytes(directory.resolve(key));
            if (bytes.length == 1) {
                String value = String.valueOf((char)bytes[0]);
                if (valid(key, value)) return value;
            }
        } catch (NoSuchFileException absent) {
            // A new installation has no saved choice yet.
        }
        return initial;
    }

    boolean write(String key, String value) throws IOException {
        if (!valid(key, value)) return false;
        save(key, new byte[]{(byte)value.charAt(0)});
        return true;
    }

    static int centimeters(String value) {
        if (value == null || value.length() != 3) return 0;
        int n = 0;
        for (int i = 0; i < 3; i++) {
            int digit = value.charAt(i) - '0';
            if (digit < 0 || digit > 9) return 0;
            n = n * 10 + digit;
        }
        return n >= 100 && n <= 250 ? n : 0;
    }

    int height() throws IOException {
        try {
            byte[] bytes = Files.readAllBytes(directory.resolve(STATURE));
            return bytes.length == 1 && (bytes[0] & 255) >= 100 && (bytes[0] & 255) <= 250
                    ? bytes[0] & 255 : 0;
        } catch (NoSuchFileException absent) {
            return 0;
        }
    }

    boolean saveHeight(int cm) throws IOException {
        if (cm < 100 || cm > 250) return false;
        save(STATURE, new byte[]{(byte)cm});
        return true;
    }

    private void save(String key, byte[] bytes) throws IOException {
        Files.createDirectories(directory);
        Path pending = Files.createTempFile(directory, ".new-", ".tmp");
        try {
            Files.write(pending, bytes);
            Files.move(pending, directory.resolve(key), StandardCopyOption.ATOMIC_MOVE,
                       StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(pending);
        }
    }
}
