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
        appendWarmupLog("warmup-ok");
        // Adaptive SetupOptions warm-up (build-87): first-ever construction
        // works on the main thread on some devices (Tecno, build-77 era)
        // but wedges it on others (ColorOS), while construction on a
        // background thread before any main-thread construction breaks
        // gomobile Seq init on some devices (SB-021 hang/restart loop).
        // So try once on the main thread, persist the outcome, and never
        // retry a path that already killed or hung this process.
        File probeStateFile = new File(getFilesDir(), "setup-probe-state");
        String probeState = readSmallFile(probeStateFile);
        if ("started".equals(probeState)) {
            writeSmallFile(probeStateFile, "skip");
            appendWarmupLog("setupoptions-main-skipped: previous main-thread construction never returned");
        } else if (!"skip".equals(probeState)) {
            writeSmallFile(probeStateFile, "started");
            try {
                Object created = new io.nekohasekai.libbox.SetupOptions();
                writeSmallFile(probeStateFile, "ok");
                appendWarmupLog("setupoptions-ok ref=" + System.identityHashCode(created));
            } catch (Throwable error) {
                writeSmallFile(probeStateFile, "skip");
                appendWarmupLog("setupoptions-main-failed: " + error);
                Log.e(TAG, "libbox SetupOptions main-thread probe failed", error);
            }
        } else {
            appendWarmupLog("setupoptions-main-skipped (state=skip)");
        }
    }

    private String readSmallFile(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String line = reader.readLine();
            return line == null ? "" : line.trim();
        } catch (Throwable ignored) { return ""; }
    }

    private void writeSmallFile(File file, String value) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(value.getBytes(StandardCharsets.UTF_8));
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
