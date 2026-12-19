package com.asappscba.trackingsystem;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

/** Cuando el celular se prende de nuevo, si la ubicación estaba activada, la vuelve a arrancar. */
public class ArranqueReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        if (!UbicacionService.prefs(context).getBoolean("activo", false)) return;
        try {
            ContextCompat.startForegroundService(context, new Intent(context, UbicacionService.class));
        } catch (Exception e) {
            // Android no deja arrancarlo desde acá: se arranca al abrir la app
        }
    }
}
