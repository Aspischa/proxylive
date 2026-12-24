package com.proxylive.app;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(android.os.Bundle savedInstanceState) {
        registerPlugin(WireGuardVpnPlugin.class);
        registerPlugin(SingBoxVpnPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
