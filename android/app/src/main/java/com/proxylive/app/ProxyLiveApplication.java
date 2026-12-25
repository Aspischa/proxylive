package com.proxylive.app;

import android.app.Application;
import android.os.Build;

import io.nekohasekai.libbox.Libbox;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;

/**
 * Application entry point.
 *
 * <p>Build-94: SFA order restored for the very first gomobile crosscall.
 * Official sing-box-for-android calls {@code Libbox.setLocale(...)} on the
 * main thread in Application.onCreate (every process), and only then
 * constructs SetupOptions on a background thread. Builds 91-93 proved
 * that making the first crosscall (SetupOptions ctor, then setLocale)
 * from the service startup thread intermittently wedges/kills the
 * :singbox process on ColorOS (SB-020/SB-021). So: main-thread setLocale
 * here, in the :singbox process only, before the service starts.
 *
 * <p>Guard: the shared restart counter (restart-count.txt, reset by the
 * service on every manual connect and on success) caps these attempts —
 * if even the main-thread crosscall wedges this process, we give up
 * after a few tries instead of ANR-looping forever, and the service-side
 * SB-020 path remains as fallback.
 */
public class ProxyLiveApplication extends Application {
    private static final String RESTART_COUNT_FILE = "restart-count.txt";

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isSingBoxProcess()) return;
        int attempts = readRestartCount();
        if (attempts >= 3) {
            appendWarmupLog("app-setlocale-skipped attempts=" + attempts);
            return;
        }
        writeRestartCount(attempts + 1);
        try {
            Libbox.setLocale("en");
            appendWarmupLog("app-setlocale-ok");
        } catch (Throwable error) {
            appendWarmupLog("app-setlocale-failed: " + error);
        }
    }

    private boolean isSingBoxProcess() {
        String process = "";
        if (Build.VERSION.SDK_INT >= 28) {
            process = Application.getProcessName();
        } else {
            try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/cmdline"))) {
                String line = reader.readLine();
                if (line != null) process = line.split("\0")[0];
            } catch (Exception ignored) { }
        }
        return process != null && process.endsWith(":singbox");
    }

    private int readRestartCount() {
        try (BufferedReader reader = new BufferedReader(new FileReader(new File(getFilesDir(), RESTART_COUNT_FILE)))) {
            String line = reader.readLine();
            return line == null ? 0 : Integer.parseInt(line.trim());
        } catch (Throwable ignored) { return 0; }
    }

    private void writeRestartCount(int count) {
        try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), RESTART_COUNT_FILE))) {
            out.write(String.valueOf(count).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) { }
    }

    private void appendWarmupLog(String line) {
        try {
            File log = new File(getFilesDir(), "warmup.log");
            if (log.length() > 8192) log.delete();
            try (FileOutputStream out = new FileOutputStream(log, true)) {
                out.write((System.currentTimeMillis() + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }
}
