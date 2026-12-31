package dev.qph.swift;

import android.content.Context;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashSet;
import java.util.Set;

/** Fixed read-only Magisk payload. No downloaded files, shell, system
 * service, permission changes or privileged fallback. All file operations
 * are on the dedicated input thread. An APK by itself cannot enable this.
 */
final class DkRuntime implements DkPipeline.Launcher {
    private static final File ROOT = new File("/system/app/QPHTracker/dk");
    private static final String EXECUTABLE = "qph-dk-input";
    private final Context context;

    DkRuntime(Context app) { context = app; }

    @Override public int heightCm() {
        try { return new SwiftSettings(context.getNoBackupFilesDir()).height(); }
        catch (IOException | RuntimeException unavailable) { return 0; }
    }

    @Override public Process start() throws IOException {
        File program = new File(ROOT, EXECUTABLE);
        if (!program.isFile() || !program.canExecute()) throw new IOException();
        try (InputStream list = context.getAssets().open("qph/dk-runtime.sha256")) {
            verify(ROOT, list);
        }
        return command().start();
    }

    // Quest's linker treats /system/app/.../dk as a standalone executable,
    // outside the /system/bin namespace. libandroid.so transitively needs
    // libicu, libsurfaceforge and libnativehelper from these read-only paths.
    // Keep the verified DK directory first. Never inherit user search paths.
    static ProcessBuilder command() {
        ProcessBuilder command = new ProcessBuilder(new File(ROOT,EXECUTABLE).getAbsolutePath());
        command.directory(ROOT);
        command.environment().clear();
        command.environment().put("LD_LIBRARY_PATH", new File(ROOT, "libs").getAbsolutePath()
                + ":/apex/com.android.i18n/lib64:/system_ext/lib64:/apex/com.android.art/lib64");
        command.redirectError(new File("/dev/null"));
        return command;
    }

    static void verify(File root, InputStream manifest) throws IOException {
        if (!root.isDirectory() || !root.equals(root.getCanonicalFile())) throw new IOException();
        BufferedReader reader = new BufferedReader(new InputStreamReader(manifest, StandardCharsets.US_ASCII));
        Set<String> names = new HashSet<>();
        MessageDigest digest;
        try { digest = MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException unavailable) { throw new IOException(); }
        String line;
        byte[] buf = new byte[65536];
        while ((line = reader.readLine()) != null) {
            if (line.length() > 256 || !line.matches("[0-9a-f]{64}  [0-9A-Za-z_+./-]+")) throw new IOException();
            String name = line.substring(66);
            if (!(name.equals(EXECUTABLE) || name.matches("libs/lib[0-9A-Za-z_+.]+\\.so") ||
                    name.matches("models/s1/(s|w|w_p|f)/model/[0-9A-Za-z_.]+\\.cpt")) ||
                    !names.add(name) || names.size() > 14) throw new IOException();
            File file = new File(root, name);
            if (!file.isFile() || !file.equals(file.getCanonicalFile()) || file.length() > 32L*1024*1024)
                throw new IOException();
            digest.reset();
            try (InputStream input = new FileInputStream(file)) {
                for (int n; (n = input.read(buf)) != -1;) digest.update(buf, 0, n);
            }
            byte[] hash = digest.digest();
            for (int i = 0; i < hash.length; ++i) {
                int value = Integer.parseInt(line.substring(i*2, i*2+2), 16);
                if (value != (hash[i] & 255)) throw new IOException();
            }
        }
        if (names.size() != 14 || !names.contains(EXECUTABLE)) throw new IOException();
    }
}
