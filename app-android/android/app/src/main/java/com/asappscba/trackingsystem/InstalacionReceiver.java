package com.asappscba.trackingsystem;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/**
 * Recibe el resultado de instalar una versión nueva. Si Android pide confirmación (la primera vez,
 * o si el celular no deja instalar solo), abre esa pantalla para que se toque "Actualizar".
 */
public class InstalacionReceiver extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        int estado = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
        if (estado == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmar = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmar != null) {
                confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try { context.startActivity(confirmar); } catch (Exception e) { /* queda para la próxima apertura */ }
            }
        }
    }
}
