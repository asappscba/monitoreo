package com.asappscba.trackingsystem;

import android.Manifest;
import android.app.DownloadManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.Settings;
import android.webkit.WebView;

import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;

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

    /**
     * Baja la versión nueva de la app (solo desde el GitHub del proyecto) y abre la instalación de Android.
     * La instalación es automática en Android 12 o más cuando esta misma app instaló la versión anterior;
     * la primera vez (o en celulares más viejos) Android pide confirmar con un toque en "Actualizar".
     */
    @PluginMethod
    public void actualizar(final PluginCall call) {
        final Context c = getContext().getApplicationContext();
        String url = call.getString("url");
        if (url == null || !url.startsWith("https://github.com/asappscba/monitoreo/releases/download/")) {
            call.reject("dirección no permitida");
            return;
        }
        JSObject r = new JSObject();
        boolean automatico = Boolean.TRUE.equals(call.getBoolean("automatico", false));
        if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
            // Primero hay que permitir que esta app instale actualizaciones (si es automático, solo avisa)
            if (!automatico) {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    c.startActivity(i);
                } catch (Exception e) { /* sin pantalla para abrir */ }
            }
            r.put("permiso", false);
            call.resolve(r);
            return;
        }
        try {
            final File archivo = new File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tracking-system-nueva.apk");
            if (archivo.exists()) archivo.delete();
            DownloadManager dm = (DownloadManager) c.getSystemService(Context.DOWNLOAD_SERVICE);
            DownloadManager.Request pedido = new DownloadManager.Request(Uri.parse(url))
                    .setTitle("TRACKING SYSTEM: versión nueva")
                    .setMimeType("application/vnd.android.package-archive")
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(c, Environment.DIRECTORY_DOWNLOADS, "tracking-system-nueva.apk");
            final long id = dm.enqueue(pedido);
            BroadcastReceiver fin = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    if (intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1) != id) return;
                    try { ctx.unregisterReceiver(this); } catch (Exception e) { /* ya estaba */ }
                    instalarApk(ctx, archivo);
                }
            };
            ContextCompat.registerReceiver(c, fin, new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE), ContextCompat.RECEIVER_EXPORTED);
            r.put("permiso", true);
            r.put("descargando", true);
            call.resolve(r);
        } catch (Exception e) {
            call.reject("no se pudo bajar: " + e.getMessage());
        }
    }

    /**
     * Instala con el instalador de Android pidiendo que NO haga falta confirmar. Android lo respeta (12 o más)
     * cuando esta app fue la que instaló la versión anterior; si no, pide confirmar (InstalacionReceiver).
     */
    private static void instalarApk(Context ctx, File archivo) {
        try {
            if (!archivo.exists() || archivo.length() < 100_000) return;
            PackageInstaller pi = ctx.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = pi.createSession(params);
            try (PackageInstaller.Session sesion = pi.openSession(id)) {
                try (FileInputStream in = new FileInputStream(archivo); OutputStream out = sesion.openWrite("tracking-system", 0, archivo.length())) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    sesion.fsync(out);
                }
                Intent resultado = new Intent(ctx, InstalacionReceiver.class);
                int banderas = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                sesion.commit(PendingIntent.getBroadcast(ctx, id, resultado, banderas).getIntentSender());
            }
        } catch (Exception e) {
            // Último recurso: abrir el archivo con el instalador de siempre
            try {
                Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", archivo);
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(i);
            } catch (Exception e2) { /* queda la notificación de descarga para tocarla */ }
        }
    }

    /** Abre el menú de compartir de Android con la imagen del QR (WhatsApp, Drive, Galería, impresoras…). */
    @PluginMethod
    public void compartirImagen(final PluginCall call) {
        String b64 = call.getString("base64");
        if (b64 == null || b64.isEmpty()) {
            call.reject("falta la imagen");
            return;
        }
        try {
            Context c = getContext();
            byte[] datos = android.util.Base64.decode(b64, android.util.Base64.DEFAULT);
            File dir = new File(c.getCacheDir(), "qr");
            dir.mkdirs();
            File f = new File(dir, "qr-tracking-system.png");
            try (FileOutputStream o = new FileOutputStream(f)) { o.write(datos); }
            Uri uri = FileProvider.getUriForFile(c, c.getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("image/png");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, "QR TRACKING SYSTEM");
            i.setClipData(ClipData.newRawUri("QR", uri));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getActivity().startActivity(Intent.createChooser(i, "Compartir el QR"));
            call.resolve();
        } catch (Exception e) {
            call.reject("no se pudo compartir: " + e.getMessage());
        }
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
