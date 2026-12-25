package com.proxylive.app;

import android.app.Application;

/**
 * Application entry point.
 *
 * <p>Build-90: the libbox warm-up (Libbox.touch() plus a one-time
 * main-thread SetupOptions probe, builds 66-89) is removed. That was our
 * own invention — official SFA never touches libbox from Application
 * beyond a guarded setLocale. On ColorOS devices the first SetupOptions
 * crosscall on the main thread never returns (SB-021): the :singbox
 * process ANR-died at launch and the service then hung the same way.
 * SFA constructs SetupOptions and calls Libbox.setup on a background
 * thread from the service startup path; SingBoxVpnService now does
 * exactly the same, so no libbox calls remain in Application.
 */
public class ProxyLiveApplication extends Application {
}
