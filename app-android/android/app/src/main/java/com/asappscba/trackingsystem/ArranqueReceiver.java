package com.asappscba.trackingsystem;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import androidx.core.content.ContextCompat;

/** Cuando el celular se prende de nuevo o la app se actualiza, si la ubicación estaba activada, la vuelve a arrancar. */
public class ArranqueReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String accion = intent.getAction();
        // Al prender el celular o después de instalar una versión nueva de la app
        if (!Intent.ACTION_BOOT_COMPLETED.equals(accion) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(accion)) return;
        if (!UbicacionService.prefs(context).getBoolean("activo", false)) return;
        try {
            ContextCompat.startForegroundService(context, new Intent(context, UbicacionService.class));
        } catch (Exception e) {
            // Android no deja arrancarlo desde acá: se arranca al abrir la app
        }
    }
}
