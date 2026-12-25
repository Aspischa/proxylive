package com.proxylive.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import io.nekohasekai.libbox.CommandServer;
import io.nekohasekai.libbox.CommandServerHandler;
import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.OverrideOptions;
import io.nekohasekai.libbox.PlatformInterface;
import io.nekohasekai.libbox.RoutePrefix;
import io.nekohasekai.libbox.RoutePrefixIterator;
import io.nekohasekai.libbox.SetupOptions;
import io.nekohasekai.libbox.StringIterator;
import io.nekohasekai.libbox.TunOptions;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Android VPN host for sing-box/libbox. Reflection keeps this bridge tolerant of generated gomobile API details. */
public class SingBoxVpnService extends VpnService {
    public static final String ACTION_CONNECT = "com.proxylive.app.SINGBOX_CONNECT";
    public static final String ACTION_DISCONNECT = "com.proxylive.app.SINGBOX_DISCONNECT";
    public static final String EXTRA_CONFIG = "config";
    public static final String EXTRA_PROFILE_ID = "profileId";
    public static final String EXTRA_PACKAGES = "includedApplications";
    private static final String TAG = "LiveTGProxySingBox";
    private static final String CHANNEL_ID = "singbox-vpn";
    private static final String LAST_CONFIG_FILE = "last-connect-config.json";
    private static final String LAST_PACKAGES_FILE = "last-connect-packages.txt";
    private static final String RESTART_COUNT_FILE = "restart-count.txt";
    private static final int MAX_INIT_RESTARTS = 5;
    private static final Object LIBBOX_SETUP_LOCK = new Object();
    private static volatile boolean libboxSetupComplete;
    public static final String ACTION_STATUS = "com.proxylive.app.SINGBOX_STATUS";
    public static final String STATUS_PREFS = "singbox_runtime_status";
    public static final String STATUS_STATE = "state";
    public static final String STATUS_ERROR = "error";
    public static final String STATUS_UPDATED_AT = "updatedAt";
    public static volatile String state = "disconnected";
    public static volatile String lastError = "";

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if ("connected".equals(state)) {
                getSharedPreferences(STATUS_PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS)
                        .edit().putLong(STATUS_UPDATED_AT, System.currentTimeMillis()).apply();
                broadcastState();
                mainHandler.postDelayed(this, 5000);
            }
        }
    };
    private ParcelFileDescriptor tun;
    private volatile CommandServer commandServer;
    private List<String> allowedPackages = Collections.emptyList();
    private volatile boolean stopping;
    private volatile String startupPhaseCode = "SB-000";
    private volatile long phaseStartMs = 0L;
    private volatile long lastWatchdogDumpMs = 0L;
    private volatile Thread startupThread;

    private void publishPhase(String code, String label) {
        startupPhaseCode = code;
        phaseStartMs = System.currentTimeMillis();
        lastWatchdogDumpMs = 0L;
        appendTrail(code + " " + label);
        Log.i(TAG, "startup phase " + code + ": " + label);
        publishState("connecting", code + " · " + label);
    }

    /**
     * If the startup thread stays on one phase for too long (e.g. SB-021
     * creating the libbox options object), dump its stack trace into logcat
     * and into the published status error, so the JS notification carries
     * the exact stuck frame without needing adb on the device.
     */
    private void startPhaseWatchdog(final Thread thread) {
        Thread watchdog = new Thread(() -> {
            while (true) {
                // Sleep first: the startup thread may not have been started yet
                // when this watchdog is created (isAlive() race).
                try { Thread.sleep(2000); } catch (InterruptedException e) { return; }
                try {
                    if (!thread.isAlive()) return;
                    if (!"connecting".equals(state)) return;
                    long now = System.currentTimeMillis();
                    long reference = Math.max(phaseStartMs, lastWatchdogDumpMs);
                    if (reference == 0L || now - reference < 8000) continue;
                    long stuckMs = now - phaseStartMs;
                    // Heartbeat first, without capturing the stack: capturing the
                    // stack of a thread wedged in native code can block the caller,
                    // and a blocked prefs publishState must not stop the halt
                    // guarantee below either. Every risky step runs with a timeout
                    // on a child thread, and the dump also goes to a plain file.
                    String heartbeat = startupPhaseCode + " · ЗАВИСЛО " + (stuckMs / 1000)
                            + "с на фазе, поток " + thread.getName() + " (снимаю стек…)";
                    publishQuietlyWithTimeout("connecting", heartbeat);
                    String captured = captureStackWithTimeout(thread);
                    String detail = startupPhaseCode + " · ЗАВИСЛО " + (stuckMs / 1000)
                            + "с на фазе, поток " + thread.getName() + ":\n" + captured;
                    writeDumpFile(detail);
                    appendTrail("WATCHDOG " + startupPhaseCode + " stuckMs=" + stuckMs);
                    if (stuckMs >= 50000) {
                        // The startup thread is wedged and keeps LIBBOX_SETUP_LOCK,
                        // so every later connect attempt would block behind it
                        // forever. The dump is already on disk (watchdog-dump.txt,
                        // surfaced by the plugin status call); halt this
                        // (:singbox) process so the next attempt starts clean.
                        publishQuietlyWithTimeout("error", truncateDetail(detail));
                        android.os.Process.killProcess(android.os.Process.myPid());
                        return;
                    }
                    publishQuietlyWithTimeout("connecting", truncateDetail(detail));
                    lastWatchdogDumpMs = System.currentTimeMillis();
                } catch (Throwable loopError) {
                    if (System.currentTimeMillis() - phaseStartMs >= 50000
                            && "connecting".equals(state)) {
                        android.os.Process.killProcess(android.os.Process.myPid());
                        return;
                    }
                }
            }
        }, "singbox-watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private String truncateDetail(String detail) {
        return detail.length() > 1800 ? detail.substring(0, 1800) : detail;
    }

    /** Best-effort status publish: a wedged prefs commit must never block the watchdog thread. */
    private void publishQuietlyWithTimeout(final String nextState, final String error) {
        Thread publisher = new Thread(() -> {
            try { publishState(nextState, error); } catch (Throwable ignored) { }
        }, "singbox-publish");
        publisher.setDaemon(true);
        publisher.start();
        try { publisher.join(1500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    /** Stack capture on a child thread with a timeout: capturing a thread stuck in native code can block. */
    private String captureStackWithTimeout(final Thread thread) {
        final AtomicReference<String> captured = new AtomicReference<>();
        Thread capturer = new Thread(() -> {
            try {
                StringBuilder dump = new StringBuilder();
                for (StackTraceElement frame : thread.getStackTrace()) {
                    if (dump.length() > 0) dump.append("\n");
                    dump.append("at ").append(frame.toString());
                    if (dump.length() > 1500) break;
                }
                captured.set(dump.length() == 0 ? "(пустой стек)" : dump.toString());
            } catch (Throwable captureError) {
                captured.set("(стек не снялся: " + captureError + ")");
            }
            try {
                // dumpNativeStackTrace is not in the public SDK stubs: call it
                // reflectively (all-threads native dump when available).
                File nativeDump = new File(getFilesDir(), "native-dump.txt");
                String nativeText = null;
                try {
                    Object result = android.os.Debug.class.getMethod("dumpNativeStackTrace").invoke(null);
                    if (result instanceof String) nativeText = (String) result;
                } catch (Throwable ignored) { }
                try (FileOutputStream out = new FileOutputStream(nativeDump, false)) {
                    if (nativeText != null) {
                        out.write(nativeText.getBytes(StandardCharsets.UTF_8));
                    } else {
                        android.os.Debug.class.getMethod("dumpNativeStackTrace", java.io.FileDescriptor.class)
                            .invoke(null, out.getFD());
                    }
                }
            } catch (Throwable ignored) { }
        }, "singbox-stackcap");
        capturer.setDaemon(true);
        capturer.start();
        try { capturer.join(2500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        String value = captured.get();
        return value == null ? "(стек недоступен: поток в нативном коде)" : value;
    }

    /** Append-only startup phase trail on disk; the plugin status call surfaces its tail to the UI. */
    private void appendTrail(String line) {
        try {
            File trail = new File(getFilesDir(), "startup-trail.log");
            if (trail.length() > 16384) trail.delete();
            try (FileOutputStream out = new FileOutputStream(trail, true)) {
                out.write((System.currentTimeMillis() + " " + line + "\n").getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }

    private void writeTunDiag(String detail) {
        try {
            File diag = new File(getFilesDir(), "tun-diag.txt");
            try (FileOutputStream out = new FileOutputStream(diag, false)) {
                out.write(detail.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }

    private void writeDumpFile(String detail) {
        try {
            File dump = new File(getFilesDir(), "watchdog-dump.txt");
            try (FileOutputStream out = new FileOutputStream(dump, false)) {
                out.write(detail.getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
    }

    private void publishState(String nextState, String error) {
        state = nextState;
        lastError = error == null ? "" : error;
        getSharedPreferences(STATUS_PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS).edit()
                .putString(STATUS_STATE, state)
                .putString(STATUS_ERROR, lastError)
                .putLong(STATUS_UPDATED_AT, System.currentTimeMillis())
                .commit();
        broadcastState();
    }

    private String persistedStatusState() {
        try {
            return getSharedPreferences(STATUS_PREFS, Context.MODE_MULTI_PROCESS)
                    .getString(STATUS_STATE, state);
        } catch (Throwable ignored) {
            return state;
        }
    }

    private void broadcastState() {
        Intent update = new Intent(ACTION_STATUS)
                .setPackage(getPackageName())
                .putExtra(STATUS_STATE, state)
                .putExtra(STATUS_ERROR, lastError)
                .putExtra(STATUS_UPDATED_AT, System.currentTimeMillis());
        sendBroadcast(update);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || ACTION_DISCONNECT.equals(intent.getAction())) {
            if (intent == null && tryRestartFromPersisted()) {
                return START_STICKY;
            }
            // Sticky restart after a watchdog halt (null intent) must not
            // erase the published error with an empty "disconnected".
            if (intent == null && "error".equals(persistedStatusState())) {
                stopSelf();
                return START_NOT_STICKY;
            }
            stopTunnel();
            return START_NOT_STICKY;
        }
        if (!ACTION_CONNECT.equals(intent.getAction())) return START_NOT_STICKY;
        // Ignore duplicate starts while libbox is starting or already owns the VPN interface.
        if ("connecting".equals(state) || "connected".equals(state)) return START_NOT_STICKY;
        String config = intent.getStringExtra(EXTRA_CONFIG);
        ArrayList<String> packages = intent.getStringArrayListExtra(EXTRA_PACKAGES);
        allowedPackages = packages == null ? Collections.emptyList() : new ArrayList<>(packages);
        if (config == null || config.length() > 262144 || allowedPackages.isEmpty()) {
            fail("Неполная конфигурация sing-box или не выбраны приложения.");
            return START_NOT_STICKY;
        }
        try {
            startForeground(48, buildNotification("Запуск sing-box…"));
        } catch (Throwable error) {
            fail("Android не разрешил запустить VPN-службу: " + (error.getMessage() == null ? error.toString() : error.getMessage()));
            return START_NOT_STICKY;
        }
        persistLastConnect(config, allowedPackages);
        writeRestartCount(0);
        stopping = false;
        publishPhase("SB-000", "Запуск службы sing-box");
        try { new File(getFilesDir(), "watchdog-dump.txt").delete(); } catch (Throwable ignored) { }
        final String finalConfig = config;
        // gomobile/Go calls on a plain thread can hit the Android goroutine
        // stack limitation (golang/go#68760); give the startup thread a large
        // stack so creating the first libbox objects cannot wedge on it.
        Thread startThread = new Thread(null, () -> startCore(finalConfig), "singbox-start", 8 * 1024 * 1024);
        startupThread = startThread;
        startPhaseWatchdog(startThread);
        startThread.start();
        return START_STICKY;
    }

    private void persistLastConnect(String config, List<String> packages) {
        try {
            try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), LAST_CONFIG_FILE))) {
                out.write(config.getBytes(StandardCharsets.UTF_8));
            }
            StringBuilder joined = new StringBuilder();
            for (String p : packages) joined.append(p).append('\n');
            try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), LAST_PACKAGES_FILE))) {
                out.write(joined.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Throwable ignored) { }
    }

    private void clearPersistedConnect() {
        try { new File(getFilesDir(), LAST_CONFIG_FILE).delete(); } catch (Throwable ignored) { }
        try { new File(getFilesDir(), LAST_PACKAGES_FILE).delete(); } catch (Throwable ignored) { }
        try { new File(getFilesDir(), RESTART_COUNT_FILE).delete(); } catch (Throwable ignored) { }
    }

    private int readRestartCount() {
        try (java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.FileReader(new File(getFilesDir(), RESTART_COUNT_FILE)))) {
            String line = reader.readLine();
            return line == null ? 0 : Integer.parseInt(line.trim());
        } catch (Throwable ignored) { return 0; }
    }

    private void writeRestartCount(int count) {
        try (FileOutputStream out = new FileOutputStream(new File(getFilesDir(), RESTART_COUNT_FILE))) {
            out.write(String.valueOf(count).getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) { }
    }

    private String readWholeFile(File file) {
        try (java.io.InputStream in = new java.io.FileInputStream(file)) {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunks = new byte[8192];
            int n;
            while ((n = in.read(chunks)) > 0) buffer.write(chunks, 0, n);
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) { return null; }
    }

    private boolean isInitPhase(String code) {
        if (code == null) return false;
        return code.equals("SB-020") || code.startsWith("SB-021") || code.startsWith("SB-022")
                || code.startsWith("SB-023") || code.startsWith("SB-024") || code.startsWith("SB-025")
                || code.startsWith("SB-026") || code.startsWith("SB-027") || code.startsWith("SB-028")
                || code.startsWith("SB-029") || code.startsWith("SB-030");
    }

    /** First gomobile crosscalls, on this big-stack startup thread and
     *  before any SetupOptions construction (SFA calls setLocale first;
     *  we do it here, under the setup lock). Tolerant via reflection: a
     *  binding without these methods simply skips. */
    private void initGoRuntimeReflectively() {
        try {
            java.lang.reflect.Method setLocale = Libbox.class.getMethod("setLocale", String.class);
            setLocale.invoke(null, "en");
            appendTrail("SB-020 setLocale-ok");
        } catch (Throwable error) {
            appendTrail("SB-020 setLocale-skip: " + error);
        }
        try {
            java.lang.reflect.Method version = Libbox.class.getMethod("version");
            Object value = version.invoke(null);
            appendTrail("SB-020 version-ok: " + value);
        } catch (Throwable error) {
            appendTrail("SB-020 version-skip: " + error);
        }
    }

    /** Sticky-restart resume: after a native crash or watchdog kill during
     *  flaky libbox init, the system restarts this foreground service with
     *  a null intent. Resume from the persisted config a bounded number of
     *  times instead of dying — init that crashes intermittently (seen on
     *  ColorOS, SB-021) usually succeeds within a few fresh processes. */
    private boolean tryRestartFromPersisted() {
        String config = readWholeFile(new File(getFilesDir(), LAST_CONFIG_FILE));
        if (config == null || config.isEmpty() || config.length() > 262144) return false;
        int count = readRestartCount();
        if (count >= MAX_INIT_RESTARTS) {
            appendTrail("RESTART-GIVEUP count=" + count);
            return false;
        }
        String packagesText = readWholeFile(new File(getFilesDir(), LAST_PACKAGES_FILE));
        if (packagesText == null || packagesText.trim().isEmpty()) return false;
        List<String> packages = new ArrayList<>();
        for (String p : packagesText.split("\n")) {
            String t = p.trim();
            if (!t.isEmpty()) packages.add(t);
        }
        if (packages.isEmpty()) return false;
        allowedPackages = packages;
        writeRestartCount(count + 1);
        try {
            startForeground(48, buildNotification("Повторная инициализация sing-box…"));
        } catch (Throwable error) {
            return false;
        }
        stopping = false;
        appendTrail("SB-000R Перезапуск службы после сбоя инициализации, попытка " + (count + 1));
        publishPhase("SB-000", "Перезапуск службы sing-box (попытка " + (count + 1) + ")");
        try { new File(getFilesDir(), "watchdog-dump.txt").delete(); } catch (Throwable ignored) { }
        final String finalConfig = config;
        Thread startThread = new Thread(null, () -> startCore(finalConfig), "singbox-start", 8 * 1024 * 1024);
        startupThread = startThread;
        startPhaseWatchdog(startThread);
        startThread.start();
        return true;
    }

    private String pageSizeBytes() {
        try {
            Class<?> constants = Class.forName("android.system.OsConstants");
            int name = -1;
            for (java.lang.reflect.Field field : constants.getDeclaredFields()) {
                if (field.getName().contains("PAGE") && java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                    try { name = field.getInt(null); break; } catch (Throwable ignored) { }
                }
            }
            if (name < 0) return "?";
            Object result = android.system.Os.class.getMethod("sysconf", int.class).invoke(null, name);
            return String.valueOf(result);
        } catch (Throwable ignored) {
            return "?";
        }
    }

    private void ensureLibboxSetup(File base, File work, File cache) throws Exception {
        if (libboxSetupComplete) return;
        synchronized (LIBBOX_SETUP_LOCK) {
            if (libboxSetupComplete) return;
            publishPhase("SB-010", "Проверка каталогов (Android " + Build.VERSION.RELEASE + " SDK " + Build.VERSION.SDK_INT + ", pageSize=" + pageSizeBytes() + ")");
            if (!base.isDirectory() || !work.isDirectory() || !cache.isDirectory()) {
                throw new IllegalStateException("Не удалось подготовить каталог libbox для файлов приложения.");
            }
            // Locale only changes libbox's diagnostic language. Skip this optional native call during
            // startup so it cannot block the VPN path before setup; libbox's built-in locale is safe.
            publishPhase("SB-020", "Предварительная инициализация рантайма Go");
            initGoRuntimeReflectively();
            publishPhase("SB-021", "Создание объекта параметров libbox (поток " + Thread.currentThread().getName() + ")");
            SetupOptions setup = new SetupOptions();
            publishPhase("SB-022", "Объект параметров libbox создан, передача базового каталога");
            setup.setBasePath(base.getAbsolutePath());
            publishPhase("SB-023", "Передача рабочего каталога libbox");
            setup.setWorkingPath(work.getAbsolutePath());
            publishPhase("SB-024", "Передача временного каталога libbox");
            setup.setTempPath(cache.getAbsolutePath());
            publishPhase("SB-025", "Настройка буфера журналов libbox");
            setup.setLogMaxLines(3000);
            publishPhase("SB-026", "Настройка режима отладки libbox");
            setup.setDebug(false);
            // Align with upstream SFA Bugs.fixAndroidStack: workaround for the
            // Go Android goroutine-stack issue (golang/go#68760) on API 24-25
            // and API 28+. Without it the native runtime can wedge on some
            // devices during early libbox calls.
            boolean fixAndroidStack = Build.VERSION.SDK_INT >= 28
                    || Build.VERSION.SDK_INT == 24 || Build.VERSION.SDK_INT == 25
                    || (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
            publishPhase("SB-027", "Настройка стека Android libbox (fixAndroidStack=" + fixAndroidStack + ")");
            setup.setFixAndroidStack(fixAndroidStack);
            // Remaining SFA-aligned options, applied tolerantly via reflection
            // so a binding revision without one of these setters still starts.
            publishPhase("SB-028", "Дополнительные параметры libbox");
            setSetupOptionIfPresent(setup, "setCommandServerListenPort", int.class, 0);
            setSetupOptionIfPresent(setup, "setCommandServerSecret", String.class, "");
            setSetupOptionIfPresent(setup, "setCrashReportSource", String.class, "Application");
            try {
                android.content.pm.PackageInfo info = getPackageManager().getPackageInfo(getPackageName(), 0);
                setSetupOptionIfPresent(setup, "setAppVersion", String.class, String.valueOf(info.versionCode));
                setSetupOptionIfPresent(setup, "setAppMarketingVersion", String.class, info.versionName);
            } catch (Exception ignored) { }
            try {
                org.json.JSONObject metadata = new org.json.JSONObject();
                metadata.put("os", "Android " + Build.VERSION.RELEASE);
                metadata.put("sdk", Build.VERSION.SDK_INT);
                metadata.put("manufacturer", Build.MANUFACTURER);
                metadata.put("model", Build.MODEL);
                setSetupOptionIfPresent(setup, "setPlatformMetadata", String.class, metadata.toString());
            } catch (Exception ignored) { }
            publishPhase("SB-029", "Копирование встроенных rule-set белых списков");
            copyBundledRuleSets(work);
            publishPhase("SB-030", "Вызов libbox.setup");
            Libbox.setup(setup);
            libboxSetupComplete = true;
            publishPhase("SB-040", "Библиотека sing-box готова");
        }
    }

    /** Copies bundled white-list rule-sets (assets/rule-sets/*.srs, refreshed
     *  from GitHub at build time) into the libbox working directory so local
     *  rule-sets resolve without any network download at VPN startup. Remote
     *  initial downloads raced interface detection and failed SB-070 with
     *  "no available network interface". */
    private void copyBundledRuleSets(File work) {
        String[] names = {"geoip-ru.srs", "geosite-category-ru.srs", "geosite-category-gov-ru.srs"};
        File dir = new File(work, "rule-sets");
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) return;
            for (String name : names) {
                File out = new File(dir, name);
                try (java.io.InputStream in = getAssets().open("rule-sets/" + name);
                     java.io.FileOutputStream fos = new java.io.FileOutputStream(out)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
                } catch (Throwable ignored) { }
            }
        } catch (Throwable ignored) { }
    }

    /** Tolerantly set an optional SetupOptions field via its generated setter (reflection keeps this bridge working across libbox binding revisions). */
    private void setSetupOptionIfPresent(Object setup, String setterName, Class<?> type, Object value) {
        try {
            Method setter = setup.getClass().getMethod(setterName, type);
            setter.invoke(setup, value);
        } catch (Exception ignored) {
            // Optional field not present in this binding revision — skip it.
        }
    }

    private void startCore(String config) {
        try {
            File base = getFilesDir();
            File work = getExternalFilesDir(null);
            if (work == null) work = getFilesDir();
            File cache = getCacheDir();
            base.mkdirs(); work.mkdirs(); cache.mkdirs();

            ensureLibboxSetup(base, work, cache);
            publishPhase("SB-050", "Подготовка CommandServer");
            ClassLoader libboxLoader = CommandServer.class.getClassLoader();
            PlatformInterface platform = (PlatformInterface) Proxy.newProxyInstance(
                    libboxLoader, new Class<?>[]{PlatformInterface.class}, platformHandler());
            CommandServerHandler handler = (CommandServerHandler) Proxy.newProxyInstance(
                    libboxLoader, new Class<?>[]{CommandServerHandler.class}, defaultHandler());
            commandServer = new CommandServer(handler, platform);
            publishPhase("SB-060", "Запуск CommandServer");
            commandServer.start();
            publishPhase("SB-070", "Проверка профиля и запуск VPN-интерфейса");
            commandServer.startOrReloadService(config, new OverrideOptions());
            if (stopping) {
                closeCommandServer();
                return;
            }
            publishState("connected", "");
            writeRestartCount(0);
            mainHandler.removeCallbacks(heartbeat);
            mainHandler.postDelayed(heartbeat, 5000);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(48, buildNotification("VPN подключён"));
        } catch (Throwable error) {
            Throwable cause = error;
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            String detail = "SB-ERR at " + startupPhaseCode + " · "
                    + cause.getClass().getSimpleName() + ": "
                    + (cause.getMessage() == null ? cause.toString() : cause.getMessage());
            Log.e(TAG, "sing-box startup failed at " + startupPhaseCode, cause);
            if (isInitPhase(startupPhaseCode) && readRestartCount() < MAX_INIT_RESTARTS) {
                // Flaky native init (first gomobile crosscall) on some
                // devices: a Java-level failure here often succeeds in a
                // fresh process. Die on purpose — the sticky restart
                // resumes from the persisted config.
                appendTrail("RETRY init-phase failure: " + detail);
                publishState("connecting", startupPhaseCode + " · повторная инициализация sing-box после сбоя (" + cause.getClass().getSimpleName() + ")");
                android.os.Process.killProcess(android.os.Process.myPid());
                return;
            }
            fail(detail);
        }
    }

    private InvocationHandler platformHandler() {
        return (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("toString")) return "LiveTGProxyPlatform";
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return proxy == (args == null ? null : args[0]);
            if (name.equals("usePlatformAutoDetectInterfaceControl")) return true;
            if (name.equals("autoDetectInterfaceControl")) {
                if (args != null && args.length > 0 && args[0] instanceof Number) protect(((Number) args[0]).intValue());
                return null;
            }
            if (name.equals("openTun")) return openTun(args == null || args.length == 0 ? null : (TunOptions) args[0]);
            if (name.equals("startDefaultInterfaceMonitor") || name.equals("closeDefaultInterfaceMonitor")
                    || name.equals("clearDNSCache") || name.equals("startNeighborMonitor")
                    || name.equals("closeNeighborMonitor") || name.equals("registerMyInterface")) return null;
            if (name.equals("getInterfaces")) return getLibboxInterfaces();
            if (name.equals("underNetworkExtension") || name.equals("underAppStore")
                    || name.equals("includeAllNetworks") || name.equals("usePlatformShell")
                    || name.equals("usePlatformBridge") || name.equals("usePlatformAutoRedirect")) return false;
            if (name.equals("findConnectionOwner")) return null;
            return defaultValue(method.getReturnType());
        };
    }

    private InvocationHandler defaultHandler() {
        return (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("toString")) return "LiveTGProxyCommandServerHandler";
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return proxy == (args == null ? null : args[0]);
            return defaultValue(method.getReturnType());
        };
    }

    private int openTun(TunOptions options) throws Exception {
        publishPhase("SB-080", "Чтение параметров TUN от libbox");
        if (prepare(this) != null) throw new IllegalStateException("Системное разрешение VPN не выдано.");
        if (options == null) throw new IllegalStateException("libbox не передал параметры TUN.");
        Builder builder = new Builder().setSession("Live-TG-Proxy · sing-box").setMtu(options.getMTU());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false);
        List<RoutePrefix> v4Addresses = collectPrefixes(options.getInet4Address());
        List<RoutePrefix> v6Addresses = collectPrefixes(options.getInet6Address());
        if (v4Addresses.isEmpty() && v6Addresses.isEmpty()) {
            throw new IllegalStateException("libbox передал TUN без IP-адресов; интерфейс Android не создан.");
        }
        addPrefixes(builder, v4Addresses, true);
        addPrefixes(builder, v6Addresses, true);
        List<String> dnsList = new ArrayList<>();
        StringIterator dnsServers = options.getDNSServerAddress();
        while (dnsServers != null && dnsServers.hasNext()) { String dns = dnsServers.next(); dnsList.add(dns); builder.addDnsServer(dns); }
        List<RoutePrefix> v4Routes = collectPrefixes(options.getInet4RouteRange());
        List<RoutePrefix> v6Routes = collectPrefixes(options.getInet6RouteRange());
        addPrefixes(builder, v4Routes, false);
        addPrefixes(builder, v6Routes, false);
        if (options.getAutoRoute()) {
            if (v4Routes.isEmpty()) builder.addRoute("0.0.0.0", 0);
            if (v6Routes.isEmpty()) builder.addRoute("::", 0);
            for (String packageName : allowedPackages) {
                try { builder.addAllowedApplication(packageName); }
                catch (Exception e) { Log.w(TAG, "App package unavailable: " + packageName, e); }
            }
        }
        publishPhase("SB-090", "Создание Android VPN-интерфейса");
        tun = builder.establish();
        if (tun == null) throw new IllegalStateException("Android не создал VPN-интерфейс.");
        String tunDiag = "mtu=" + options.getMTU() + " autoRoute=" + options.getAutoRoute()
                + " dns=" + dnsList + " routes4=" + v4Routes.size() + " routes6=" + v6Routes.size()
                + " addr4=" + v4Addresses.size() + " addr6=" + v6Addresses.size()
                + " packages=" + allowedPackages.size() + allowedPackages;
        writeTunDiag(tunDiag);
        appendTrail("SB-085 TUN " + tunDiag);
        // Android shows the VPN icon as soon as the TUN is established. Publish that state
        // immediately instead of waiting for all libbox startup callbacks to return.
        publishState("connected", "");
        mainHandler.removeCallbacks(heartbeat);
        mainHandler.postDelayed(heartbeat, 5000);
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(48, buildNotification("VPN-интерфейс запущен"));
        return tun.getFd();
    }

    private Object getLibboxInterfaces() throws Exception {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        if (manager == null) return createNetworkInterfaceIterator(Collections.emptyList());
        List<Object> result = new ArrayList<>();
        Class<?> model = Class.forName("io.nekohasekai.libbox.NetworkInterface");
        for (Network network : manager.getAllNetworks()) {
            LinkProperties links = manager.getLinkProperties(network);
            NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            if (links == null || capabilities == null || links.getInterfaceName() == null) continue;
            // Never report our own TUN as a usable interface: with
            // auto_detect_interface sing-box would bind outbounds to the
            // tunnel it serves itself and traffic would loop into nowhere.
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue;
            NetworkInterface networkInterface;
            try { networkInterface = NetworkInterface.getByName(links.getInterfaceName()); }
            catch (Exception ignored) { continue; }
            if (networkInterface == null) continue;
            List<String> addresses = new ArrayList<>();
            for (InterfaceAddress address : networkInterface.getInterfaceAddresses()) {
                InetAddress inet = address.getAddress();
                if (inet != null) addresses.add(inet.getHostAddress() + "/" + address.getNetworkPrefixLength());
            }
            List<String> dns = new ArrayList<>();
            for (InetAddress address : links.getDnsServers()) if (address.getHostAddress() != null) dns.add(address.getHostAddress());
            List<String> gateways = new ArrayList<>();
            links.getRoutes().stream().filter(route -> route.getDestination().getPrefixLength() == 0)
                    .map(route -> route.getGateway()).filter(address -> address != null && !address.isAnyLocalAddress())
                    .forEach(address -> gateways.add(address.getHostAddress()));
            int flags = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ? 65 : 0;
            boolean metered = !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
            result.add(createNetworkInterface(model, networkInterface.getIndex(), networkInterface.getMTU(),
                    networkInterface.getName(), addresses, flags, 0, dns, gateways, metered));
        }
        return createNetworkInterfaceIterator(result);
    }

    private Object createNetworkInterfaceIterator(List<Object> values) throws Exception {
        Class<?> iteratorType = Class.forName("io.nekohasekai.libbox.NetworkInterfaceIterator");
        final int[] index = {0};
        return Proxy.newProxyInstance(iteratorType.getClassLoader(), new Class<?>[]{iteratorType}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.equalsIgnoreCase("hasNext")) return index[0] < values.size();
            if (name.equalsIgnoreCase("next")) return index[0] < values.size() ? values.get(index[0]++) : null;
            if (name.equals("toString")) return "LiveTGProxyNetworkInterfaceIterator";
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return proxy == (args == null ? null : args[0]);
            return defaultValue(method.getReturnType());
        });
    }

    private Object createStringIterator(List<String> values) throws Exception {
        Class<?> iteratorType = Class.forName("io.nekohasekai.libbox.StringIterator");
        final int[] index = {0};
        return Proxy.newProxyInstance(iteratorType.getClassLoader(), new Class<?>[]{iteratorType}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.equalsIgnoreCase("len")) return values.size() - index[0];
            if (name.equalsIgnoreCase("hasNext")) return index[0] < values.size();
            if (name.equalsIgnoreCase("next")) return index[0] < values.size() ? values.get(index[0]++) : "";
            if (name.equals("toString")) return "LiveTGProxyStringIterator";
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return proxy == (args == null ? null : args[0]);
            return defaultValue(method.getReturnType());
        });
    }

    private Object createNetworkInterface(Class<?> type, int index, int mtu, String name, List<String> addresses,
                                          int flags, int interfaceType, List<String> dns, List<String> gateways,
                                          boolean metered) throws Exception {
        Object addressIterator = createStringIterator(addresses);
        Object dnsIterator = createStringIterator(dns);
        Object gatewayIterator = createStringIterator(gateways);
        Object[] values = {index, mtu, name, addressIterator, flags, interfaceType, dnsIterator, gatewayIterator, metered};
        for (Constructor<?> constructor : type.getDeclaredConstructors()) {
            if (constructor.getParameterCount() != values.length) continue;
            Class<?>[] parameterTypes = constructor.getParameterTypes();
            Object[] arguments = values.clone();
            boolean compatible = true;
            for (int i = 0; i < parameterTypes.length; i++) {
                if (!parameterTypes[i].isInstance(arguments[i]) && parameterTypes[i].isPrimitive()) {
                    if (parameterTypes[i] == int.class && arguments[i] instanceof Number) arguments[i] = ((Number) arguments[i]).intValue();
                    else if (parameterTypes[i] == boolean.class && arguments[i] instanceof Boolean) { }
                    else compatible = false;
                } else if (!parameterTypes[i].isInstance(arguments[i]) && !(arguments[i] instanceof Number)) {
                    compatible = false;
                }
            }
            if (compatible) { constructor.setAccessible(true); return constructor.newInstance(arguments); }
        }
        Object item = construct(type);
        setIfPresent(item, "setIndex", index);
        setIfPresent(item, "setMTU", mtu);
        setIfPresent(item, "setMtu", mtu);
        setIfPresent(item, "setName", name);
        setIfPresent(item, "setAddresses", addressIterator);
        setIfPresent(item, "setFlags", flags);
        setIfPresent(item, "setType", interfaceType);
        setIfPresent(item, "setDNSServer", dnsIterator);
        setIfPresent(item, "setDnsServer", dnsIterator);
        setIfPresent(item, "setGateway", gatewayIterator);
        setIfPresent(item, "setMetered", metered);
        return item;
    }

    private List<RoutePrefix> collectPrefixes(RoutePrefixIterator iterator) {
        List<RoutePrefix> prefixes = new ArrayList<>();
        while (iterator != null && iterator.hasNext()) {
            RoutePrefix prefix = iterator.next();
            if (prefix == null) throw new IllegalStateException("libbox вернул пустой CIDR-параметр TUN");
            prefixes.add(prefix);
        }
        return prefixes;
    }

    private void addPrefixes(Builder builder, List<RoutePrefix> prefixes, boolean address) {
        for (RoutePrefix prefix : prefixes) {
            String host = prefix.address();
            int bits = prefix.prefix();
            if (host == null || host.isEmpty() || bits < 0) {
                throw new IllegalStateException("Некорректный CIDR-параметр TUN от libbox");
            }
            if (address) builder.addAddress(host, bits); else builder.addRoute(host, bits);
        }
    }

    private Object construct(Class<?> type, String... paths) throws Exception {
        try {
            Constructor<?> empty = type.getDeclaredConstructor();
            empty.setAccessible(true);
            return empty.newInstance();
        } catch (NoSuchMethodException ignored) {
            Constructor<?> best = null;
            for (Constructor<?> candidate : type.getDeclaredConstructors()) {
                if (best == null || candidate.getParameterCount() < best.getParameterCount()) best = candidate;
            }
            if (best == null) throw new IllegalStateException("Нет конструктора для " + type.getName());
            best.setAccessible(true);
            Class<?>[] types = best.getParameterTypes();
            Object[] values = new Object[types.length];
            int pathIndex = 0;
            for (int i = 0; i < types.length; i++) {
                if (types[i] == String.class && pathIndex < paths.length) values[i] = paths[pathIndex++];
                else if (types[i] == String.class) values[i] = "";
                else values[i] = defaultValue(types[i]);
            }
            return best.newInstance(values);
        }
    }

    private void setIfPresent(Object target, String methodName, Object value) {
        try {
            for (Method method : target.getClass().getMethods()) {
                if (method.getName().equals(methodName) && method.getParameterCount() == 1) {
                    method.invoke(target, value);
                    return;
                }
            }
        } catch (Exception e) { Log.w(TAG, "Unable to set " + methodName, e); }
    }

    private Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return false;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        return null;
    }

    private Notification buildNotification(String text) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Live-TG-Proxy · sing-box")
                .setContentText(text)
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    "VPN sing-box", NotificationManager.IMPORTANCE_LOW));
        }
    }

    private void stopTunnel() {
        stopping = true;
        clearPersistedConnect();
        mainHandler.removeCallbacks(heartbeat);
        publishState("disconnected", "");
        try { closeCommandServer(); } catch (Exception e) { Log.w(TAG, "Failed to stop sing-box", e); }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
        stopForeground(true);
        stopSelf();
    }

    private void closeCommandServer() {
        CommandServer server = commandServer;
        commandServer = null;
        if (server == null) return;
        try { server.close(); }
        catch (Exception e) { Log.w(TAG, "Failed to close sing-box CommandServer", e); }
    }

    private void fail(String message) {
        mainHandler.removeCallbacks(heartbeat);
        clearPersistedConnect();
        publishState("error", message);
        Log.e(TAG, "sing-box error: " + message);
        try { closeCommandServer(); } catch (Exception ignored) { }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onRevoke() {
        stopTunnel();
        publishState("disconnected", "VPN-доступ отозван в настройках Android (система отключила туннель).");
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        stopping = true;
        mainHandler.removeCallbacks(heartbeat);
        try { closeCommandServer(); } catch (Exception ignored) { }
        if (tun != null) {
            try { tun.close(); } catch (Exception ignored) { }
            tun = null;
        }
        if ("connecting".equals(state) || "connected".equals(state)) {
            // Stopped by the system before startup finished: keep a
            // diagnosable error (with the last phase) instead of an empty
            // "disconnected" that looks like a VPN permission problem.
            publishState("error", startupPhaseCode + " · Служба остановлена Android до завершения запуска (onDestroy).");
        } else if (!"error".equals(state) && !"disconnected".equals(state)) {
            publishState("disconnected", "");
        }
        super.onDestroy();
    }

    @Override
    public android.os.IBinder onBind(Intent intent) {
        return super.onBind(intent);
    }
}
