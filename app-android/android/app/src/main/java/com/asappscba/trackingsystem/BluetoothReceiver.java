package com.asappscba.trackingsystem;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/** El celular se conectó o se desconectó de un aparato Bluetooth: solo importa el que se eligió como auto. */
public class BluetoothReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        boolean conectado = BluetoothDevice.ACTION_ACL_CONNECTED.equals(intent.getAction());
        if (!conectado && !BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(intent.getAction())) return;
        SharedPreferences p = UbicacionService.prefs(context);
        if (!p.getBoolean("autoBT", false)) return;
        BluetoothDevice d = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
        if (d == null || !d.getAddress().equals(p.getString("btMac", ""))) return;
        p.edit().putBoolean("enBT", conectado).apply();
        Auto.revisar(context);
    }
}
