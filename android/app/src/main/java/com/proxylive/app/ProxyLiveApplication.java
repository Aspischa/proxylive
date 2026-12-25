package com.proxylive.app;

import android.app.Application;
import android.os.Build;
import android.util.Log;

import io.nekohasekai.libbox.Libbox;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * Warms up gomobile/libbox class initialization on the main thread of the
 * {@code :singbox} process, before any worker thread can touch a libbox class.
 *
 * <p>Generated gomobile classes cross-call each other's {@code <clinit>}:
 * every bound class calls {@code Libbox.touch()} from its static initializer,
 * and {@code Libbox}'s own initializer loads Seq/gojni and runs native
 * {@code _init}. If the VPN startup thread initializes one class (e.g.
 * {@code SetupOptions}, phase SB-021) while another thread initializes a
 * different libbox class, the two threads can wait on each other's class
 * initialization locks forever — the connect attempt then hangs at SB-021
 * indefinitely, and the wedged thread also keeps the libbox setup lock, so
 * every retry hangs too. Serializing the whole initialization here, once,
 * on the main thread (which runs before the service and its worker threads
 * in this process) turns every later first-touch into a no-op. This is the
 * same guard other gomobile apps use against class-init races at startup.
 */
public class ProxyLiveApplication extends Application {
    private static final String TAG = "LiveTGProxyApp";

    @Override
    public void onCreate() {
        super.onCreate();
        if (!isSingBoxProcess()) return;
        try {
            Libbox.touch();
            Class.forName("io.nekohasekai.libbox.SetupOptions");
            Log.i(TAG, "libbox class initialization complete (main thread)");
        } catch (Throwable error) {
            // Non-fatal: the connect path retries initialization under its
            // own lock and watchdog, with the stack dump surfaced to the user.
            Log.e(TAG, "libbox warm-up failed; startup will retry on connect", error);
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
}
