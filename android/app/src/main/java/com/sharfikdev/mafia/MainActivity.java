package com.sharfikdev.mafia;

import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(android.os.Bundle savedInstanceState) {
        registerPlugin(MafiaAdsPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
