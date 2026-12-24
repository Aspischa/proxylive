package com.proxylive.app;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.net.VpnService;
import android.os.Build;
import android.util.Base64;

import androidx.activity.result.ActivityResult;
import androidx.annotation.Nullable;
import androidx.security.crypto.EncryptedSharedPreferences;
import androidx.security.crypto.MasterKey;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.wireguard.android.backend.Backend;
import com.wireguard.android.backend.GoBackend;
import com.wireguard.android.backend.Tunnel;
import com.wireguard.config.Config;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@CapacitorPlugin(name = "WireGuardVpn")
public class WireGuardVpnPlugin extends Plugin {
    private static final String KEY_ALIAS = "live-tg-proxy-vpn-key";
    private static final String PREFS = "live_tg_proxy_vpn_profiles";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Backend backend;
    private Tunnel activeTunnel;
    private volatile String state = "disconnected";
    private volatile String lastError = "";

    private SharedPreferences securePreferences() throws Exception {
        MasterKey key = new MasterKey.Builder(getContext())
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build();
        return EncryptedSharedPreferences.create(
                getContext(), PREFS, key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM);
    }

    private Backend backend() {
        if (backend == null) backend = new GoBackend(getContext().getApplicationContext());
        return backend;
    }

    private Tunnel tunnel() {
        if (activeTunnel == null) {
            activeTunnel = new Tunnel() {
                @Override public String getName() { return "LiveTGProxy"; }
                @Override public void onStateChange(State newState) {
                    state = newState == State.UP ? "connected" : "disconnected";
                }
            };
        }
        return activeTunnel;
    }

    @PluginMethod
    public void getInstalledApps(PluginCall call) {
        try {
            PackageManager pm = getContext().getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN, null);
            launcher.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved;
            if (Build.VERSION.SDK_INT >= 33) {
                resolved = pm.queryIntentActivities(launcher, PackageManager.ResolveInfoFlags.of(0));
            } else {
                //noinspection deprecation
                resolved = pm.queryIntentActivities(launcher, 0);
            }
            List<JSObject> apps = new ArrayList<>();
            Set<String> seenPackages = new HashSet<>();
            String ownPackage = getContext().getPackageName();
            for (ResolveInfo info : resolved) {
                String packageName = info.activityInfo == null ? null : info.activityInfo.packageName;
                if (packageName == null || packageName.equals(ownPackage) || !seenPackages.add(packageName)) continue;
                JSObject item = new JSObject();
                item.put("packageName", packageName);
                item.put("label", info.loadLabel(pm).toString());
                try {
                    Drawable icon = info.loadIcon(pm);
                    Bitmap bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(bitmap);
                    icon.setBounds(0, 0, canvas.getWidth(), canvas.getHeight());
                    icon.draw(canvas);
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes);
                    bitmap.recycle();
                    item.put("iconData", "data:image/png;base64," + Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP));
                } catch (Exception ignored) { }
                apps.add(item);
            }
            Collections.sort(apps, Comparator.comparing(a -> a.optString("label").toLowerCase(Locale.ROOT)));
            JSArray result = new JSArray();
            for (JSObject app : apps) result.put(app);
            JSObject response = new JSObject();
            response.put("apps", result);
            call.resolve(response);
        } catch (Exception exception) {
            call.reject("Не удалось прочитать список приложений: " + exception.getMessage());
        }
    }

    @PluginMethod
    public void listProfiles(PluginCall call) {
        try {
            SharedPreferences preferences = securePreferences();
            JSArray profiles = new JSArray();
            for (String key : preferences.getAll().keySet()) {
                if (!key.startsWith("profile:") || key.endsWith(":name")) continue;
                JSObject item = new JSObject();
                item.put("id", key.substring("profile:".length()));
                item.put("name", preferences.getString(key + ":name", "WireGuard"));
                profiles.put(item);
            }
            JSObject response = new JSObject();
            response.put("profiles", profiles);
            call.resolve(response);
        } catch (Exception exception) {
            call.reject("Зашифрованное хранилище ещё не настроено: " + exception.getMessage());
        }
    }

    @PluginMethod
    public void saveProfile(PluginCall call) {
        String id = call.getString("id");
        String name = call.getString("name", "WireGuard");
        String config = call.getString("config");
        if (id == null || !id.matches("[a-zA-Z0-9_-]{1,80}") || config == null || config.length() > 65536) {
            call.reject("Некорректный идентификатор или конфигурация WireGuard.");
            return;
        }
        try {
            Config.parse(new ByteArrayInputStream(config.getBytes(StandardCharsets.UTF_8)));
            SharedPreferences preferences = securePreferences();
            preferences.edit().putString("profile:" + id, config).putString("profile:" + id + ":name", name).apply();
            JSObject response = new JSObject();
            response.put("saved", true);
            call.resolve(response);
        } catch (Exception exception) {
            call.reject("Не удалось сохранить профиль WireGuard: " + exception.getMessage());
        }
    }

    @PluginMethod
    public void deleteProfile(PluginCall call) {
        String id = call.getString("id");
        if (id == null || !id.matches("[a-zA-Z0-9_-]{1,80}")) {
            call.reject("Некорректный идентификатор профиля.");
            return;
        }
        executor.execute(() -> {
            try {
                if (state.equals("connected")) {
                    backend().setState(tunnel(), Tunnel.State.DOWN, null);
                    state = "disconnected";
                }
                SharedPreferences preferences = securePreferences();
                preferences.edit().remove("profile:" + id).remove("profile:" + id + ":name").apply();
                call.resolve();
            } catch (Exception exception) {
                call.reject("Не удалось удалить профиль: " + exception.getMessage());
            }
        });
    }

    @PluginMethod
    public void connect(PluginCall call) {
        String profileId = call.getString("profileId");
        JSArray selectedApps = call.getArray("includedApplications");
        if (profileId == null || selectedApps == null || selectedApps.length() == 0) {
            call.reject("Выберите WireGuard-профиль и хотя бы одно приложение для маршрутизации.");
            return;
        }
        Intent permissionIntent = VpnService.prepare(getContext());
        if (permissionIntent != null) {
            startActivityForResult(call, permissionIntent, "vpnPermissionResult");
        } else {
            startConnection(call);
        }
    }

    @ActivityCallback
    private void vpnPermissionResult(PluginCall call, ActivityResult result) {
        if (call == null) return;
        if (result.getResultCode() != android.app.Activity.RESULT_OK) {
            call.reject("Системное разрешение VPN не выдано.", "VPN_PERMISSION_DENIED");
            return;
        }
        startConnection(call);
    }

    private void startConnection(PluginCall call) {
        String profileId = call.getString("profileId");
        JSArray includedApps = call.getArray("includedApplications");
        if (profileId == null || includedApps == null || includedApps.length() == 0) {
            call.reject("Выберите хотя бы одно приложение для маршрутизации.");
            return;
        }
        List<String> allowed = new ArrayList<>();
        try {
            JSONArray jsonApps = includedApps;
            for (int i = 0; i < jsonApps.length(); i++) {
                String packageName = jsonApps.optString(i, "");
                if (!packageName.isEmpty() && packageName.matches("[a-zA-Z0-9_.]+") && !packageName.equals(getContext().getPackageName())) {
                    allowed.add(packageName);
                }
            }
        } catch (Exception exception) {
            call.reject("Некорректный список приложений.");
            return;
        }
        if (allowed.isEmpty()) {
            call.reject("Выберите хотя бы одно приложение, кроме Live-TG-Proxy.");
            return;
        }
        final String finalId = profileId;
        final List<String> finalApps = allowed;
        state = "connecting";
        lastError = "";
        executor.execute(() -> {
            try {
                String raw = securePreferences().getString("profile:" + finalId, null);
                if (raw == null) throw new IllegalArgumentException("Профиль не найден. Импортируйте .conf ещё раз.");
                String routed = withAllowedApplications(raw, finalApps);
                Config config = Config.parse(new ByteArrayInputStream(routed.getBytes(StandardCharsets.UTF_8)));
                Tunnel.State result = backend().setState(tunnel(), Tunnel.State.UP, config);
                state = result == Tunnel.State.UP ? "connected" : "disconnected";
                JSObject response = new JSObject();
                response.put("state", state);
                response.put("routedApps", finalApps.size());
                call.resolve(response);
            } catch (Exception exception) {
                state = "disconnected";
                lastError = exception.getMessage() == null ? "Неизвестная ошибка WireGuard." : exception.getMessage();
                call.reject("Не удалось запустить WireGuard: " + lastError, exception);
            }
        });
    }

    private String withAllowedApplications(String source, List<String> packages) {
        StringBuilder output = new StringBuilder();
        boolean inInterface = false;
        boolean injected = false;
        StringBuilder entries = new StringBuilder();
        for (String line : source.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (trimmed.equalsIgnoreCase("[Interface]")) {
                if (inInterface && !injected) appendIncluded(packages, output);
                inInterface = true;
                injected = false;
                output.append(line).append('\n');
                continue;
            }
            if (trimmed.startsWith("[")) {
                if (inInterface && !injected) appendIncluded(packages, output);
                inInterface = false;
                injected = true;
                output.append(line).append('\n');
                continue;
            }
            if (inInterface && (trimmed.toLowerCase(Locale.ROOT).startsWith("includedapplications") || trimmed.toLowerCase(Locale.ROOT).startsWith("excludedapplications"))) continue;
            output.append(line).append('\n');
        }
        if (inInterface && !injected) appendIncluded(packages, output);
        return output.toString();
    }

    private void appendIncluded(List<String> packages, StringBuilder output) {
        output.append("IncludedApplications = ").append(String.join(", ", packages)).append('\n');
    }

    @PluginMethod
    public void disconnect(PluginCall call) {
        executor.execute(() -> {
            try {
                if (backend != null && activeTunnel != null) backend.setState(activeTunnel, Tunnel.State.DOWN, null);
                state = "disconnected";
                call.resolve();
            } catch (Exception exception) {
                call.reject("Не удалось отключить WireGuard: " + exception.getMessage());
            }
        });
    }

    @PluginMethod
    public void status(PluginCall call) {
        JSObject response = new JSObject();
        response.put("state", state);
        response.put("error", lastError);
        call.resolve(response);
    }

    @Override
    protected void handleOnDestroy() {
        executor.shutdown();
        super.handleOnDestroy();
    }
}
