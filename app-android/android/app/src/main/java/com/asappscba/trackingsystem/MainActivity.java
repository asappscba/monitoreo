package com.asappscba.trackingsystem;

import android.os.Bundle;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        // El plugin propio de ubicación en segundo plano (tiene que registrarse antes del super)
        registerPlugin(UbicacionPlugin.class);
        super.onCreate(savedInstanceState);
    }
}
