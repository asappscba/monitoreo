package com.asappscba.trackingsystem;

import android.os.Bundle;
import android.webkit.WebView;
import androidx.activity.OnBackPressedCallback;
import com.getcapacitor.BridgeActivity;

public class MainActivity extends BridgeActivity {
    @Override
    public void onCreate(Bundle savedInstanceState) {
        // El plugin propio de ubicación en segundo plano (tiene que registrarse antes del super)
        registerPlugin(UbicacionPlugin.class);
        super.onCreate(savedInstanceState);
        // El "atrás" de Android vuelve a la pantalla anterior del panel; en el mapa, deja la app en segundo plano
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                WebView web = getBridge() == null ? null : getBridge().getWebView();
                if (web != null && web.canGoBack()) web.goBack(); else moveTaskToBack(true);
            }
        });
    }
}
