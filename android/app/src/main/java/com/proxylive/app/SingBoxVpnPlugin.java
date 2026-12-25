package com.proxylive.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;

import androidx.activity.result.ActivityResult;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

@CapacitorPlugin(name = "SingBoxVpn")
public class SingBoxVpnPlugin extends Plugin {
    private static final String PREFS = "live_tg_proxy_singbox_profiles";
    public static volatile String runtimeState = "disconnected";
    public static volatile String runtimeError = "";
    public static volatile long runtimeUpdatedAt = 0L;
    public static void updateRuntimeStatus(String state, String error, long updatedAt) {
        if (updatedAt >= runtimeUpdatedAt) {
            runtimeState = state == null ? "disconnected" : state;
            runtimeError = error == null ? "" : error;
            runtimeUpdatedAt = updatedAt;
        }
    }

    private final ExecutorService networkExecutor = Executors.newSingleThreadExecutor();
    private volatile java.net.ServerSocket oauthServerSocket;
    private volatile String pendingOAuthCode;
    private volatile String pendingOAuthError;
    private final ExecutorService probeExecutor = Executors.newFixedThreadPool(4);

    private SharedPreferences securePreferences() throws Exception {
        MasterKey key = new MasterKey.Builder(getContext())
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();
        return EncryptedSharedPreferences.create(
                getContext(), PREFS, key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
    }

    @PluginMethod
    public void fetchSubscription(PluginCall call) {
        String input = call.getString("url");
        if (input == null || input.length() > 4096) { call.reject("Неверная ссылка подписки."); return; }
        networkExecutor.execute(() -> {
            HttpURLConnection connection = null;
            try {
                URL current = new URL(input);
                for (int redirects = 0; redirects <= 5; redirects++) {
                    if (!"https".equalsIgnoreCase(current.getProtocol())) throw new IllegalArgumentException("Разрешены только HTTPS-ссылки.");
                    connection = (HttpURLConnection) current.openConnection();
                    connection.setInstanceFollowRedirects(false);
                    connection.setConnectTimeout(12000);
                    connection.setReadTimeout(18000);
                    connection.setRequestProperty("Accept", "text/plain, application/yaml, application/json, */*");
                    connection.setRequestProperty("User-Agent", "Live-TG-Proxy/1.0");
                    int status = connection.getResponseCode();
                    if (status >= 300 && status < 400) {
                        String location = connection.getHeaderField("Location");
                        connection.disconnect(); connection = null;
                        if (location == null || redirects == 5) throw new IllegalStateException("Слишком много перенаправлений.");
                        current = new URL(current, location);
                        continue;
                    }
                    if (status < 200 || status >= 300) throw new IllegalStateException("Сервер подписки ответил HTTP " + status);
                    if (connection.getContentLengthLong() > 2_000_000) throw new IllegalStateException("Подписка больше 2 МБ.");
                    try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                        byte[] buffer = new byte[8192]; int count;
                        while ((count = stream.read(buffer)) != -1) {
                            if (output.size() + count > 2_000_000) throw new IllegalStateException("Подписка больше 2 МБ.");
                            output.write(buffer, 0, count);
                        }
                        JSObject result = new JSObject();
                        result.put("content", new String(output.toByteArray(), StandardCharsets.UTF_8));
                        call.resolve(result);
                    }
                    return;
                }
            } catch (Exception e) {
                call.reject("Не удалось загрузить подписку: " + e.getMessage(), e);
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
    }

    private Network findUnderlyingInternetNetwork() {
        ConnectivityManager connectivity = getContext().getSystemService(ConnectivityManager.class);
        if (connectivity == null) return null;
        for (Network network : connectivity.getAllNetworks()) {
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(network);
            if (caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return network;
        }
        return null;
    }

    @PluginMethod
    public void probeNodes(PluginCall call) {
        JSArray nodes = call.getArray("nodes");
        if (nodes == null || nodes.length() > 20) {
            call.reject("Проверяйте не более 20 узлов за раз.");
            return;
        }
        Network probeNetwork = findUnderlyingInternetNetwork();
        if (probeNetwork == null) {
            call.reject("Не найдено обычное подключение к интернету; VPN-узлы не проверялись.");
            return;
        }
        networkExecutor.execute(() -> {
            try {
                JSONArray input = nodes;
                List<Future<JSObject>> pending = new ArrayList<>();
                for (int i = 0; i < input.length(); i++) {
                    org.json.JSONObject node = input.optJSONObject(i);
                    if (node == null) continue;
                    final String id = node.optString("id", "");
                    final String host = node.optString("host", "");
                    final String protocol = node.optString("protocol", "").toLowerCase(java.util.Locale.ROOT);
                    final int port = node.optInt("port", 0);
                    pending.add(probeExecutor.submit(() -> probeOne(id, host, port, protocol, probeNetwork)));
                }
                JSArray results = new JSArray();
                for (Future<JSObject> result : pending) results.put(result.get());
                JSObject response = new JSObject();
                response.put("results", results);
                call.resolve(response);
            } catch (Exception e) {
                call.reject("Не удалось проверить узлы: " + e.getMessage(), e);
            }
        });
    }

    private JSObject probeOne(String id, String host, int port, String protocol, Network network) {
        JSObject result = new JSObject();
        result.put("id", id);
        if (protocol.equals("hy2") || protocol.equals("hysteria2") || protocol.equals("tuic")) {
            result.put("status", "udp-unknown");
            result.put("detail", "Для UDP нужен протокольный handshake; TCP-проверка неприменима.");
            return result;
        }
        if (host.isEmpty() || host.length() > 253 || port < 1 || port > 65535) {
            result.put("status", "unreachable");
            result.put("detail", "Некорректный адрес или порт.");
            return result;
        }
        final InetAddress[] addresses;
        try {
            addresses = network.getAllByName(host);
        } catch (Exception dnsError) {
            result.put("status", "unknown");
            result.put("detail", "Не удалось разрешить DNS; узел оставлен в списке.");
            return result;
        }
        if (addresses.length == 0) {
            result.put("status", "unknown");
            result.put("detail", "DNS не вернул адрес; узел оставлен в списке.");
            return result;
        }
        long started = System.nanoTime();
        Exception lastError = null;
        // Use only the underlying non-VPN network and require two failed TCP connects before pruning.
        for (int attempt = 0; attempt < 2; attempt++) {
            for (int addressIndex = 0; addressIndex < Math.min(addresses.length, 2); addressIndex++) {
                InetAddress address = addresses[addressIndex];
                try (Socket socket = new Socket()) {
                    network.bindSocket(socket);
                    socket.connect(new InetSocketAddress(address, port), 1600);
                    result.put("status", "reachable");
                    result.put("latencyMs", (System.nanoTime() - started) / 1_000_000L);
                    result.put("detail", "TCP-порт отвечает; авторизация и работа прокси этим тестом не гарантируются.");
                    return result;
                } catch (Exception e) {
                    lastError = e;
                }
            }
            if (attempt == 0) {
                try { Thread.sleep(200); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    result.put("status", "unknown");
                    result.put("detail", "Проверка прервана; узел оставлен в списке.");
                    return result;
                }
            }
        }
        result.put("status", "unreachable");
        result.put("detail", lastError == null ? "Нет ответа" : lastError.getClass().getSimpleName());
        return result;
    }

    @PluginMethod
    public void saveNode(PluginCall call) {
        String id = call.getString("id");
        String name = call.getString("name", "sing-box node");
        String config = call.getString("config");
        if (id == null || !id.matches("[a-zA-Z0-9_-]{1,100}") || config == null || config.length() > 262144) {
            call.reject("Некорректный профиль sing-box.");
            return;
        }
        try {
            new org.json.JSONObject(config);
            securePreferences().edit()
                    .putString("node:" + id, config)
                    .putString("node:" + id + ":name", name)
                    .apply();
            JSObject result = new JSObject();
            result.put("saved", true);
            call.resolve(result);
        } catch (Exception e) {
            call.reject("Не удалось сохранить профиль sing-box: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void listNodes(PluginCall call) {
        try {
            JSArray nodes = new JSArray();
            for (String key : securePreferences().getAll().keySet()) {
                if (!key.startsWith("node:") || key.endsWith(":name")) continue;
                JSObject item = new JSObject();
                item.put("id", key.substring("node:".length()));
                item.put("name", securePreferences().getString(key + ":name", "sing-box node"));
                nodes.put(item);
            }
            JSObject result = new JSObject();
            result.put("nodes", nodes);
            call.resolve(result);
        } catch (Exception e) {
            call.reject("Не удалось прочитать профили sing-box: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void deleteNode(PluginCall call) {
        String id = call.getString("id");
        if (id == null || !id.matches("[a-zA-Z0-9_-]{1,100}")) {
            call.reject("Некорректный профиль.");
            return;
        }
        try {
            securePreferences().edit().remove("node:" + id).remove("node:" + id + ":name").apply();
            call.resolve();
        } catch (Exception e) {
            call.reject("Не удалось удалить профиль: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void connect(PluginCall call) {
        String id = call.getString("id");
        JSArray includedApplications = call.getArray("includedApplications");
        if (id == null || includedApplications == null || includedApplications.length() == 0) {
            call.reject("Сначала отметьте приложения для маршрутизации.");
            return;
        }
        try {
            JSONArray input = includedApplications;
            List<String> packages = new ArrayList<>();
            for (int i = 0; i < input.length(); i++) {
                String packageName = input.optString(i, "");
                if (packageName.matches("[A-Za-z0-9_.]+") && !packageName.equals(getContext().getPackageName())) packages.add(packageName);
            }
            if (packages.isEmpty()) {
                call.reject("Выберите хотя бы одно приложение.");
                return;
            }
            String config = securePreferences().getString("node:" + id, null);
            if (config == null) {
                call.reject("Профиль не найден. Импортируйте узел ещё раз.");
                return;
            }
            Intent permissionIntent = VpnService.prepare(getContext());
            if (permissionIntent != null) {
                startActivityForResult(call, permissionIntent, "vpnPermissionResult");
            } else {
                startService(call, id, packages, config);
            }
        } catch (Exception e) {
            call.reject("Не удалось подготовить sing-box: " + e.getMessage(), e);
        }
    }

    @ActivityCallback
    private void vpnPermissionResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != android.app.Activity.RESULT_OK) {
            call.reject("Системное разрешение VPN не выдано.", "VPN_PERMISSION_DENIED");
            return;
        }
        String id = call.getString("id");
        JSArray apps = call.getArray("includedApplications");
        try {
            JSONArray input = apps;
            List<String> packages = new ArrayList<>();
            for (int i = 0; i < input.length(); i++) packages.add(input.optString(i, ""));
            String config = securePreferences().getString("node:" + id, null);
            if (config == null) throw new IllegalArgumentException("Профиль не найден.");
            startService(call, id, packages, config);
        } catch (Exception e) {
            call.reject("Не удалось запустить sing-box: " + e.getMessage(), e);
        }
    }

    private void startService(PluginCall call, String id, List<String> packages, String config) {
        Intent intent = new Intent(getContext(), SingBoxVpnService.class);
        intent.setAction(SingBoxVpnService.ACTION_CONNECT);
        intent.putExtra(SingBoxVpnService.EXTRA_CONFIG, config);
        intent.putExtra(SingBoxVpnService.EXTRA_PROFILE_ID, id);
        intent.putStringArrayListExtra(SingBoxVpnService.EXTRA_PACKAGES, new ArrayList<>(packages));
        try {
            androidx.core.content.ContextCompat.startForegroundService(getContext(), intent);
            JSObject result = new JSObject();
            result.put("state", "connecting");
            result.put("routedApps", packages.size());
            call.resolve(result);
        } catch (Exception e) {
            call.reject("Не удалось запустить VPN-службу: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void disconnect(PluginCall call) {
        try {
            Intent intent = new Intent(getContext(), SingBoxVpnService.class);
            intent.setAction(SingBoxVpnService.ACTION_DISCONNECT);
            getContext().startService(intent);
            call.resolve();
        } catch (Exception e) {
            call.reject("Не удалось отключить VPN: " + e.getMessage(), e);
        }
    }

    @PluginMethod
    public void status(PluginCall call) {
        JSObject result = new JSObject();
        SharedPreferences runtime = getContext().getSharedPreferences(
                SingBoxVpnService.STATUS_PREFS, Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
        long diskUpdatedAt = runtime.getLong(SingBoxVpnService.STATUS_UPDATED_AT, 0L);
        if (diskUpdatedAt > runtimeUpdatedAt) {
            updateRuntimeStatus(runtime.getString(SingBoxVpnService.STATUS_STATE, "disconnected"),
                    runtime.getString(SingBoxVpnService.STATUS_ERROR, ""), diskUpdatedAt);
        }
        String state = runtimeState;
        String error = runtimeError;
        long updatedAt = runtimeUpdatedAt;
        if (("connected".equals(state) && System.currentTimeMillis() - updatedAt > 15000)
                || ("connecting".equals(state) && System.currentTimeMillis() - updatedAt > 60000)) {
            state = "disconnected";
            error = "VPN-служба остановилась; нажмите подключение ещё раз.";
        }
        if (!"connected".equals(state)) {
            // Surface the on-disk startup trail and watchdog dump: the shared
            // prefs alone can lag behind a wedged native thread, the files
            // written by the service process cannot. Same-app files are
            // readable here (same UID, cross-process).
            StringBuilder enriched = new StringBuilder(error == null ? "" : error);
            String trail = readTail(new File(getContext().getFilesDir(), "startup-trail.log"), 1200).trim();
            if (!trail.isEmpty()) enriched.append("\nФазы старта:\n").append(trail);
            String dump = readTail(new File(getContext().getFilesDir(), "watchdog-dump.txt"), 1800).trim();
            if (!dump.isEmpty()) enriched.append("\nДамп watchdog:\n").append(dump);
            String warmup = readTail(new File(getContext().getFilesDir(), "warmup.log"), 600).trim();
            if (!warmup.isEmpty()) enriched.append("\nПрогрев libbox:\n").append(warmup);
            String nativeDump = readTail(new File(getContext().getFilesDir(), "native-dump.txt"), 1500).trim();
            if (!nativeDump.isEmpty()) enriched.append("\nНативный стек:\n").append(nativeDump);
            error = enriched.toString();
        }
        result.put("state", state);
        result.put("error", error);
        result.put("updatedAt", updatedAt);
        if ("connected".equals(state)) {
            String tunDiag = readTail(new File(getContext().getFilesDir(), "tun-diag.txt"), 800).trim();
            if (!tunDiag.isEmpty()) result.put("tunDiag", tunDiag);
        }
        call.resolve(result);
    }

    @PluginMethod
    public void startOAuthListener(PluginCall call) {
        // Loopback OAuth redirect receiver for the Google sign-in flow:
        // the browser redirects to http://127.0.0.1:<port>/oauth2redirect?code=...
        // and this one-shot listener hands the code to the web layer via
        // pollOAuth(). Binds loopback only, accepts a single connection,
        // and times out after 3 minutes.
        int port = call.getInt("port", 8765);
        if (oauthServerSocket != null && !oauthServerSocket.isClosed()) {
            JSObject ready = new JSObject();
            ready.put("started", true);
            ready.put("port", port);
            call.resolve(ready);
            return;
        }
        pendingOAuthCode = null;
        pendingOAuthError = null;
        Thread listener = new Thread(() -> {
            try {
                java.net.ServerSocket server = new java.net.ServerSocket(port, 1, java.net.InetAddress.getLoopbackAddress());
                server.setSoTimeout(180000);
                oauthServerSocket = server;
                java.net.Socket socket = server.accept();
                socket.setSoTimeout(10000);
                java.io.BufferedReader reader = new java.io.BufferedReader(
                        new java.io.InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                String requestLine = reader.readLine();
                String header;
                while ((header = reader.readLine()) != null && !header.isEmpty()) { }
                String query = "";
                if (requestLine != null) {
                    int q = requestLine.indexOf('?');
                    if (q >= 0) {
                        int sp = requestLine.indexOf(' ', q);
                        query = requestLine.substring(q + 1, sp > q ? sp : requestLine.length());
                    }
                }
                java.util.Map<String, String> params = new java.util.HashMap<>();
                for (String pair : query.split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq > 0) {
                        params.put(java.net.URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8.name()),
                                java.net.URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8.name()));
                    }
                }
                pendingOAuthCode = params.get("code");
                pendingOAuthError = params.get("error");
                String page = "<!doctype html><html><head><meta charset=utf-8><title>Live-TG-Proxy</title></head>"
                        + "<body style='font-family:sans-serif;text-align:center;padding:48px 20px'>"
                        + "<h2>Вход выполнен</h2><p>Можно вернуться в приложение Live-TG-Proxy — вход завершится автоматически.</p>"
                        + "</body></html>";
                byte[] body = page.getBytes(StandardCharsets.UTF_8);
                java.io.OutputStream out = socket.getOutputStream();
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "
                        + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                out.write(body);
                out.flush();
                socket.close();
            } catch (Exception e) {
                if (pendingOAuthCode == null && pendingOAuthError == null) {
                    pendingOAuthError = "listener: " + (e.getMessage() == null ? e.toString() : e.getMessage());
                }
            } finally {
                closeOAuthListener();
            }
        }, "oauth-listener");
        listener.setDaemon(true);
        listener.start();
        JSObject result = new JSObject();
        result.put("started", true);
        result.put("port", port);
        call.resolve(result);
    }

    @PluginMethod
    public void pollOAuth(PluginCall call) {
        JSObject result = new JSObject();
        if (pendingOAuthCode != null) {
            result.put("code", pendingOAuthCode);
            pendingOAuthCode = null;
            closeOAuthListener();
        } else if (pendingOAuthError != null) {
            result.put("error", pendingOAuthError);
            pendingOAuthError = null;
            closeOAuthListener();
        }
        call.resolve(result);
    }

    @PluginMethod
    public void stopOAuthListener(PluginCall call) {
        pendingOAuthCode = null;
        pendingOAuthError = null;
        closeOAuthListener();
        call.resolve();
    }

    private void closeOAuthListener() {
        try {
            java.net.ServerSocket server = oauthServerSocket;
            oauthServerSocket = null;
            if (server != null) server.close();
        } catch (Exception ignored) { }
    }

    @PluginMethod
    public void proxyDelay(PluginCall call) {
        // Real end-to-end check through the running sing-box core via its
        // loopback Clash API: tests generate_204 through the selected
        // outbound group, so a dead free node (TCP answers, VLESS does not)
        // is reported instead of a hollow "connected".
        networkExecutor.execute(() -> {
            HttpURLConnection connection = null;
            JSObject result = new JSObject();
            try {
                String tag = call.getString("tag", "proxy");
                if (tag == null || !tag.matches("[A-Za-z0-9_-]{1,64}")) tag = "proxy";
                int timeoutMs = call.getInt("timeoutMs", 9000);
                if (timeoutMs < 3000) timeoutMs = 3000;
                if (timeoutMs > 12000) timeoutMs = 12000;
                String testUrl = URLEncoder.encode("https://www.gstatic.com/generate_204", StandardCharsets.UTF_8.name());
                URL url = new URL("http://127.0.0.1:19090/proxies/" + URLEncoder.encode(tag, StandardCharsets.UTF_8.name()) + "/delay?timeout=" + timeoutMs + "&url=" + testUrl);
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(3000);
                connection.setReadTimeout(timeoutMs + 3000);
                connection.setRequestProperty("Authorization", "Bearer proxylive-local");
                int status = connection.getResponseCode();
                InputStream stream = status >= 200 && status < 400 ? connection.getInputStream() : connection.getErrorStream();
                StringBuilder body = new StringBuilder();
                if (stream != null) {
                    try (InputStream in = stream) {
                        byte[] buffer = new byte[1024];
                        int count;
                        while ((count = in.read(buffer)) != -1 && body.length() < 4096) body.append(new String(buffer, 0, count, StandardCharsets.UTF_8));
                    }
                }
                result.put("tag", tag);
                result.put("httpStatus", status);
                result.put("body", body.toString());
                if (status == 200) {
                    JSONObject parsed = new JSONObject(body.toString());
                    int delay = parsed.optInt("delay", 0);
                    result.put("ok", delay > 0);
                    result.put("delay", delay);
                } else {
                    result.put("ok", false);
                    result.put("error", "Clash API ответил HTTP " + status + ": " + body);
                }
            } catch (Exception e) {
                result.put("ok", false);
                result.put("error", e.getMessage() == null ? e.toString() : e.getMessage());
            } finally {
                if (connection != null) connection.disconnect();
            }
            call.resolve(result);
        });
    }

    private String readTail(File file, int maxChars) {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            long length = raf.length();
            if (length == 0) return "";
            int toRead = (int) Math.min(length, maxChars * 2);
            raf.seek(length - toRead);
            byte[] bytes = new byte[toRead];
            raf.readFully(bytes);
            String text = new String(bytes, StandardCharsets.UTF_8);
            return text.length() > maxChars ? text.substring(text.length() - maxChars) : text;
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    protected void handleOnDestroy() {
        networkExecutor.shutdownNow();
        probeExecutor.shutdownNow();
        super.handleOnDestroy();
    }
}
