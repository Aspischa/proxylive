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

import io.nekohasekai.libbox.Libbox;
import io.nekohasekai.libbox.SetupOptions;

import java.io.File;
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
import java.util.Locale;

/** Android VPN host for sing-box/libbox. Reflection keeps this bridge tolerant of generated gomobile API details. */
public class SingBoxVpnService extends VpnService {
    public static final String ACTION_CONNECT = "com.proxylive.app.SINGBOX_CONNECT";
    public static final String ACTION_DISCONNECT = "com.proxylive.app.SINGBOX_DISCONNECT";
    public static final String EXTRA_CONFIG = "config";
    public static final String EXTRA_PROFILE_ID = "profileId";
    public static final String EXTRA_PACKAGES = "includedApplications";
    private static final String TAG = "LiveTGProxySingBox";
    private static final String CHANNEL_ID = "singbox-vpn";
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
    private Object commandServer;
    private List<String> allowedPackages = Collections.emptyList();
    private volatile boolean stopping;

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
        publishState("connecting", "");
        stopping = false;
        final String finalConfig = config;
        new Thread(() -> startCore(finalConfig), "singbox-start").start();
        return START_STICKY;
    }

    private void ensureLibboxSetup(File base, File work, File cache) throws Exception {
        if (libboxSetupComplete) return;
        synchronized (LIBBOX_SETUP_LOCK) {
            if (libboxSetupComplete) return;
            publishState("connecting", "Инициализация локали библиотеки sing-box");
            try {
                Libbox.setLocale(Locale.getDefault().toLanguageTag().replace('-', '_'));
            } catch (Exception localeError) {
                // Locale affects messages only; an unsupported device locale must not block VPN startup.
                Log.w(TAG, "Unsupported libbox locale; using the built-in fallback", localeError);
            }
            publishState("connecting", "Создание параметров библиотеки sing-box");
            SetupOptions setup = new SetupOptions();
            setup.setBasePath(base.getAbsolutePath());
            setup.setWorkingPath(work.getAbsolutePath());
            setup.setTempPath(cache.getAbsolutePath());
            setup.setLogMaxLines(3000);
            setup.setDebug(false);
            publishState("connecting", "Запуск libbox.setup");
            Libbox.setup(setup);
            libboxSetupComplete = true;
            publishState("connecting", "Библиотека sing-box готова");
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
            publishState("connecting", "Запуск сетевого движка sing-box");
            Class<?> platformType = Class.forName("io.nekohasekai.libbox.PlatformInterface");
            Object platform = Proxy.newProxyInstance(platformType.getClassLoader(), new Class<?>[]{platformType}, platformHandler());
            Class<?> handlerType = Class.forName("io.nekohasekai.libbox.CommandServerHandler");
            Object handler = Proxy.newProxyInstance(handlerType.getClassLoader(), new Class<?>[]{handlerType}, defaultHandler());
            commandServer = findLibboxFunction("newCommandServer", 2).invoke(null, handler, platform);
            if (commandServer == null) throw new IllegalStateException("libbox не создал CommandServer");
            invoke(commandServer, "start");
            publishState("connecting", "Применение профиля и создание VPN-интерфейса");
            Class<?> overrideType = Class.forName("io.nekohasekai.libbox.OverrideOptions");
            Object overrides = construct(overrideType);
            invokeMatching(commandServer, "startOrReloadService", config, overrides);
            if (stopping) {
                closeCommandServer();
                return;
            }
            publishState("connected", "");
            mainHandler.removeCallbacks(heartbeat);
            mainHandler.postDelayed(heartbeat, 5000);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(48, buildNotification("VPN подключён"));
        } catch (Throwable error) {
            Throwable cause = error.getCause() == null ? error : error.getCause();
            Log.e(TAG, "sing-box startup failed", cause);
            fail(cause.getMessage() == null ? cause.toString() : cause.getMessage());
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
            if (name.equals("openTun")) return openTun(args == null || args.length == 0 ? null : args[0]);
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

    private int openTun(Object options) throws Exception {
        if (prepare(this) != null) throw new IllegalStateException("Системное разрешение VPN не выдано.");
        Builder builder = new Builder().setSession("Live-TG-Proxy · sing-box").setMtu(number(options, "getMtu", 1500));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) builder.setMetered(false);
        addPrefixes(builder, list(options, "getInet4Address"), true);
        addPrefixes(builder, list(options, "getInet6Address"), true);
        for (Object dns : list(options, "getDnsServerAddress")) builder.addDnsServer(String.valueOf(dns));
        List<?> v4Routes = list(options, "getInet4RouteRange");
        List<?> v6Routes = list(options, "getInet6RouteRange");
        for (Object route : v4Routes) addPrefix(builder, route, false);
        for (Object route : v6Routes) addPrefix(builder, route, false);
        if (bool(options, "getAutoRoute", true)) {
            if (v4Routes.isEmpty()) builder.addRoute("0.0.0.0", 0);
            if (v6Routes.isEmpty()) builder.addRoute("::", 0);
            for (String packageName : allowedPackages) {
                try { builder.addAllowedApplication(packageName); }
                catch (Exception e) { Log.w(TAG, "App package unavailable: " + packageName, e); }
            }
        }
        tun = builder.establish();
        if (tun == null) throw new IllegalStateException("Android не создал VPN-интерфейс.");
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

    private void addPrefixes(Builder builder, List<?> prefixes, boolean address) throws Exception {
        for (Object value : prefixes) addPrefix(builder, value, address);
    }

    private void addPrefix(Builder builder, Object value, boolean address) throws Exception {
        String host = string(value, "getAddress", "");
        int prefix = number(value, "getPrefix", -1);
        if (!host.isEmpty() && prefix >= 0) {
            if (address) builder.addAddress(host, prefix); else builder.addRoute(host, prefix);
        }
    }

    private List<?> list(Object target, String getter) {
        Object result = call(target, getter);
        return result instanceof List ? (List<?>) result : Collections.emptyList();
    }

    private int number(Object target, String getter, int fallback) {
        Object value = call(target, getter);
        return value instanceof Number ? ((Number) value).intValue() : fallback;
    }

    private boolean bool(Object target, String getter, boolean fallback) {
        Object value = call(target, getter);
        return value instanceof Boolean ? (Boolean) value : fallback;
    }

    private String string(Object target, String getter, String fallback) {
        Object value = call(target, getter);
        return value == null ? fallback : String.valueOf(value);
    }

    private Object call(Object target, String name) {
        if (target == null) return null;
        try { return target.getClass().getMethod(name).invoke(target); }
        catch (Exception ignored) { return null; }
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

    private Method findLibboxFunction(String name, int parameterCount) throws Exception {
        String[] owners = {"io.nekohasekai.libbox.Libbox", "io.nekohasekai.libbox.LibboxKt"};
        for (String owner : owners) {
            try { return findMethod(Class.forName(owner), name, parameterCount); }
            catch (ClassNotFoundException | NoSuchMethodException ignored) { }
        }
        throw new NoSuchMethodException("libbox function " + name + " not found");
    }

    private Method findMethod(Class<?> type, String name, int parameterCount) throws NoSuchMethodException {
        for (Method method : type.getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == parameterCount) return method;
            if (method.getName().equalsIgnoreCase(name) && method.getParameterCount() == parameterCount) return method;
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }

    private void invokeMatching(Object target, String name, Object first, Object second) throws Exception {
        for (Method method : target.getClass().getMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == 2
                    && method.getParameterTypes()[0].isAssignableFrom(first.getClass())
                    && method.getParameterTypes()[1].isAssignableFrom(second.getClass())) {
                method.invoke(target, first, second);
                return;
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }

    private Object invoke(Object target, String name) throws Exception {
        return target.getClass().getMethod(name).invoke(target);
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

    private void closeCommandServer() throws Exception {
        Object server = commandServer;
        commandServer = null;
        if (server == null) return;
        try { invoke(server, "goClose"); }
        catch (NoSuchMethodException e) { invoke(server, "close"); }
    }

    private void fail(String message) {
        mainHandler.removeCallbacks(heartbeat);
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
        if (!"error".equals(state)) publishState("disconnected", "");
        super.onDestroy();
    }

    @Override
    public android.os.IBinder onBind(Intent intent) {
        return super.onBind(intent);
    }
}
