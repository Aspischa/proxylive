package com.proxylive.app;

import android.app.Application;
import android.os.Build;
import android.util.Log;

import io.nekohasekai.libbox.Libbox;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.nio.charset.StandardCharsets;

/**
 * Warms up gomobile/libbox class initialization on the main thread of the
 * {@code :singbox} process, before any worker thread can touch a libbox class.
 *
 * <p>Generated gomobile classes cross-call each other's {@code <clinit>}:
 * every bound class calls {@code Libbox.touch()} from its static initializer,
 * and {@code Libbox}'s own initializer loads Seq/gojni and runs native
 * {@code _init}. Serializing that whole initialization here, once, on the
 * main thread (which runs before the service and its worker threads in this
 * process) turns every later first-touch into a no-op. Progress is appended
 * to {@code warmup.log} in the app files dir so a hang or failure here is
 * visible in diagnostics instead of being silent.
 */
public class ProxyLiveApplication extends Application {
    private static final String TAG = "LiveTGProxyApp";

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isSingBoxProcess()) return;
        appendWarmupLog("start");
        try {
            Libbox.touch();
            appendWarmupLog("touch-ok");
        } catch (Throwable error) {
            appendWarmupLog("touch-failed: " + error);
            Log.e(TAG, "libbox touch failed; startup will retry on connect", error);
            return;
        }
        // Probe SetupOptions construction off the main thread: on some
        // devices (ColorOS/Android 16) the first native constructor call
        // wedges forever, and wedging the Application main thread would
        // prevent the :singbox service from ever starting. The probe runs
        // on a daemon thread with a timeout; its outcome is logged either
        // way so diagnostics show whether construction works at all.
        Thread probe = new Thread(() -> {
            try {
                Object created = new io.nekohasekai.libbox.SetupOptions();
                appendWarmupLog("setupoptions-ok ref=" + System.identityHashCode(created));
            } catch (Throwable error) {
                appendWarmupLog("setupoptions-failed: " + error);
                Log.e(TAG, "libbox SetupOptions probe failed", error);
            }
        }, "libbox-setupoptions-probe");
        probe.setDaemon(true);
        probe.start();
        try {
            probe.join(3000);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        if (probe.isAlive()) {
            appendWarmupLog("setupoptions-timeout after 3000ms");
            Log.w(TAG, "libbox SetupOptions probe timed out; continuing Application start");
        }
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
}
