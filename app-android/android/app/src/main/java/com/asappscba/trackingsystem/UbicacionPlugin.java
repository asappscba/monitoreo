package com.asappscba.trackingsystem;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.Settings;
import android.webkit.WebView;

import androidx.core.content.ContextCompat;
import androidx.core.content.pm.PackageInfoCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

/**
 * Puente entre el panel (chofer.html) y el servicio que manda la ubicación.
 * Métodos: info, iniciar, detener, bateria, ajustes.
 */
@CapacitorPlugin(
    name = "Ubicacion",
    permissions = {
        @Permission(alias = "ubicacion", strings = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}),
        @Permission(alias = "segundoPlano", strings = {Manifest.permission.ACCESS_BACKGROUND_LOCATION}),
        @Permission(alias = "avisos", strings = {Manifest.permission.POST_NOTIFICATIONS})
    }
)
public class UbicacionPlugin extends Plugin {

    private boolean tiene(String permiso) {
        return ContextCompat.checkSelfPermission(getContext(), permiso) == PackageManager.PERMISSION_GRANTED;
    }

    private boolean tieneFina() { return tiene(Manifest.permission.ACCESS_FINE_LOCATION); }
    private boolean tieneSegundoPlano() { return Build.VERSION.SDK_INT < 29 || tiene(Manifest.permission.ACCESS_BACKGROUND_LOCATION); }
    private boolean tieneAvisos() { return Build.VERSION.SDK_INT < 33 || tiene(Manifest.permission.POST_NOTIFICATIONS); }

    private JSObject estado() {
        Context c = getContext();
        JSObject r = new JSObject();
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            r.put("version", pi.versionName);
            r.put("build", PackageInfoCompat.getLongVersionCode(pi));
        } catch (Exception e) {
            r.put("version", "?");
            r.put("build", 0);
        }
        SharedPreferences p = UbicacionService.prefs(c);
        r.put("activo", p.getBoolean("activo", false));
        r.put("corriendo", UbicacionService.corriendo);
        r.put("ultimoEnvio", p.getLong("ultimoEnvio", 0));
        r.put("ultimoCodigo", p.getInt("ultimoCodigo", 0));
        r.put("fina", tieneFina());
        r.put("segundoPlano", tieneSegundoPlano());
        r.put("avisos", tieneAvisos());
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        r.put("sinRestriccion", pm != null && pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        return r;
    }

    @PluginMethod
    public void info(PluginCall call) {
        call.resolve(estado());
    }

    @PluginMethod
    public void iniciar(PluginCall call) {
        String url = call.getString("url");
        String token = call.getString("token");
        if (url == null || !url.startsWith("https://") || token == null || token.isEmpty()) {
            call.reject("faltan la dirección o el código");
            return;
        }
        UbicacionService.prefs(getContext()).edit()
                .putString("url", url).putString("token", token).putBoolean("activo", true).apply();
        boolean silencioso = Boolean.TRUE.equals(call.getBoolean("silencioso", false));
        if (!tieneFina()) {
            if (silencioso) { call.resolve(estado()); return; }
            requestPermissionForAliases(new String[]{"ubicacion", "avisos"}, call, "tras1");
            return;
        }
        paso2(call, silencioso);
    }

    @PermissionCallback
    private void tras1(PluginCall call) {
        paso2(call, false);
    }

    private void paso2(PluginCall call, boolean silencioso) {
        if (!tieneFina()) {
            UbicacionService.prefs(getContext()).edit().putBoolean("activo", false).apply();
            call.resolve(estado());
            return;
        }
        if (!silencioso && !tieneSegundoPlano()) {
            requestPermissionForAliases(new String[]{"segundoPlano"}, call, "tras2");
            return;
        }
        arrancar(call);
    }

    @PermissionCallback
    private void tras2(PluginCall call) {
        arrancar(call);
    }

    private void arrancar(PluginCall call) {
        try {
            ContextCompat.startForegroundService(getContext(), new Intent(getContext(), UbicacionService.class));
        } catch (Exception e) {
            UbicacionService.prefs(getContext()).edit().putInt("ultimoCodigo", -2).apply();
        }
        call.resolve(estado());
    }

    @PluginMethod
    public void detener(PluginCall call) {
        UbicacionService.prefs(getContext()).edit().putBoolean("activo", false).apply();
        getContext().stopService(new Intent(getContext(), UbicacionService.class));
        call.resolve(estado());
    }

    @PluginMethod
    public void bateria(PluginCall call) {
        Context c = getContext();
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) {
            try {
                Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
            } catch (Exception e2) { /* sin pantalla para abrir */ }
        }
        call.resolve(estado());
    }

    /** Imprime la página que está abierta (con su estilo de impresión: la hoja del QR) con el servicio de Android. */
    @PluginMethod
    public void imprimir(final PluginCall call) {
        getActivity().runOnUiThread(() -> {
            try {
                PrintManager pm = (PrintManager) getActivity().getSystemService(Context.PRINT_SERVICE);
                WebView wv = getBridge().getWebView();
                String nombre = "QR TRACKING SYSTEM";
                PrintDocumentAdapter adaptador = wv.createPrintDocumentAdapter(nombre);
                pm.print(nombre, adaptador, new PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.ISO_A4).build());
                call.resolve();
            } catch (Exception e) {
                call.reject("no se pudo abrir la impresión: " + e.getMessage());
            }
        });
    }

    @PluginMethod
    public void ajustes(PluginCall call) {
        Context c = getContext();
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception e) { /* sin pantalla para abrir */ }
        call.resolve(estado());
    }
}
