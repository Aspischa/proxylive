package com.proxylive.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    private final BroadcastReceiver singBoxStatusReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            SingBoxVpnPlugin.updateRuntimeStatus(
                    intent.getStringExtra(SingBoxVpnService.STATUS_STATE),
                    intent.getStringExtra(SingBoxVpnService.STATUS_ERROR),
                    intent.getLongExtra(SingBoxVpnService.STATUS_UPDATED_AT, System.currentTimeMillis()));
        }
    };
    private boolean singBoxReceiverRegistered;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        registerPlugin(WireGuardVpnPlugin.class);
        registerPlugin(SingBoxVpnPlugin.class);
        super.onCreate(savedInstanceState);
        IntentFilter filter = new IntentFilter(SingBoxVpnService.ACTION_STATUS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(singBoxStatusReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(singBoxStatusReceiver, filter);
        }
        singBoxReceiverRegistered = true;
        SharedPreferences runtime = getSharedPreferences(SingBoxVpnService.STATUS_PREFS,
                Context.MODE_PRIVATE | Context.MODE_MULTI_PROCESS);
        SingBoxVpnPlugin.updateRuntimeStatus(
                runtime.getString(SingBoxVpnService.STATUS_STATE, "disconnected"),
                runtime.getString(SingBoxVpnService.STATUS_ERROR, ""),
                runtime.getLong(SingBoxVpnService.STATUS_UPDATED_AT, 0L));
    }

    @Override
    protected void onDestroy() {
        if (singBoxReceiverRegistered) {
            unregisterReceiver(singBoxStatusReceiver);
            singBoxReceiverRegistered = false;
        }
        super.onDestroy();
    }
}
