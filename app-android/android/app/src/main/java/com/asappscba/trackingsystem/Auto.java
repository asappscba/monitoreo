package com.asappscba.trackingsystem;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import androidx.core.content.ContextCompat;

import com.google.android.gms.location.ActivityRecognition;
import com.google.android.gms.location.ActivityTransition;
import com.google.android.gms.location.ActivityTransitionRequest;
import com.google.android.gms.location.DetectedActivity;

import java.util.ArrayList;
import java.util.List;

/**
 * "Auto encendido": prende la ubicación cuando el chofer sube al auto y la apaga un rato después de que baja.
 * Dos señales: el Bluetooth del auto y la detección de "vas en un vehículo". Con las dos prendidas, alcanza
 * con una para encender, y se apaga solo cuando ninguna dice que está en el auto.
 */
final class Auto {
    /** Cuánto se espera desde que se baja hasta apagar (más que los 5 minutos que cierran un recorrido). */
    static final long ESPERA_APAGAR_MS = 10 * 60_000;

    private Auto() { }

    /** Recalcula después de una señal: prende, o programa el apagado. */
    static void revisar(Context c) {
        SharedPreferences p = UbicacionService.prefs(c);
        boolean porBT = p.getBoolean("autoBT", false), porMov = p.getBoolean("autoMov", false);
        if (!porBT && !porMov) return;
        boolean enElAuto = (porBT && p.getBoolean("enBT", false)) || (porMov && p.getBoolean("enMov", false));
        if (!enElAuto) {
            if (p.getBoolean("activo", false)) p.edit().putLong("apagarEn", System.currentTimeMillis() + ESPERA_APAGAR_MS).apply();
            return;
        }
        p.edit().remove("apagarEn").apply();
        if (p.getString("token", "").isEmpty()) return;          // nunca se activó: no hay a dónde mandar
        p.edit().putBoolean("activo", true).apply();
        try {
            ContextCompat.startForegroundService(c, new Intent(c, UbicacionService.class));
        } catch (Exception e) {
            p.edit().putInt("ultimoCodigo", -2).apply();          // Android no dejó arrancarlo
        }
    }

    private static PendingIntent avisoMovimiento(Context c) {
        int banderas = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        return PendingIntent.getBroadcast(c, 0, new Intent(c, MovimientoReceiver.class), banderas);
    }

    /** Pide (o deja de pedir) que Android avise al entrar y salir de un vehículo, según el interruptor. */
    static void registrarMovimiento(Context c) {
        try {
            if (!UbicacionService.prefs(c).getBoolean("autoMov", false)) {
                ActivityRecognition.getClient(c).removeActivityTransitionUpdates(avisoMovimiento(c));
                return;
            }
            List<ActivityTransition> cambios = new ArrayList<>();
            for (int tipo : new int[]{ActivityTransition.ACTIVITY_TRANSITION_ENTER, ActivityTransition.ACTIVITY_TRANSITION_EXIT}) {
                cambios.add(new ActivityTransition.Builder()
                        .setActivityType(DetectedActivity.IN_VEHICLE).setActivityTransition(tipo).build());
            }
            ActivityRecognition.getClient(c)
                    .requestActivityTransitionUpdates(new ActivityTransitionRequest(cambios), avisoMovimiento(c));
        } catch (SecurityException e) {
            // sin el permiso de actividad física: el panel lo muestra
        } catch (Exception e) {
            // sin servicios de Google: no hay detección de movimiento
        }
    }
}
