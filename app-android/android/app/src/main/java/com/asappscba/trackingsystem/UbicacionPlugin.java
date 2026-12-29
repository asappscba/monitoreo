package com.asappscba.trackingsystem;

import android.Manifest;
import android.app.DownloadManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.provider.Settings;
import android.webkit.WebView;

import androidx.activity.result.ActivityResult;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import com.getcapacitor.JSArray;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.ActivityCallback;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

/**
 * Puente entre el panel (chofer.html) y el servicio que manda la ubicación.
 * Métodos: info, iniciar, detener, bateria, ajustes, imprimir, compartirImagen, actualizar, leerCaptura, progresoLectura.
 */
@CapacitorPlugin(
    name = "Ubicacion",
    permissions = {
        @Permission(alias = "ubicacion", strings = {Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}),
        @Permission(alias = "segundoPlano", strings = {Manifest.permission.ACCESS_BACKGROUND_LOCATION}),
        @Permission(alias = "avisos", strings = {Manifest.permission.POST_NOTIFICATIONS}),
        @Permission(alias = "bluetooth", strings = {Manifest.permission.BLUETOOTH_CONNECT}),
        @Permission(alias = "movimiento", strings = {Manifest.permission.ACTIVITY_RECOGNITION})
    }
)
public class UbicacionPlugin extends Plugin {

    /** Número de la descarga de la versión nueva (para mostrar el avance). */
    private static long descargaId = -1;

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
        r.put("ultimoError", p.getString("ultimoError", ""));
        r.put("viaPuente", p.getBoolean("viaPuente", false));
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
                .putString("url", url).putString("token", token).putBoolean("activo", true).remove("apagarEn").apply();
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
        UbicacionService.prefs(getContext()).edit().putBoolean("activo", false).remove("apagarEn").apply();
        getContext().stopService(new Intent(getContext(), UbicacionService.class));
        call.resolve(estado());
    }

    // ---------- "Auto encendido" (ver Auto.java) ----------
    private boolean tieneBluetooth() { return Build.VERSION.SDK_INT < 31 || tiene(Manifest.permission.BLUETOOTH_CONNECT); }
    private boolean tieneMovimiento() { return Build.VERSION.SDK_INT < 29 || tiene(Manifest.permission.ACTIVITY_RECOGNITION); }

    private JSObject auto() {
        SharedPreferences p = UbicacionService.prefs(getContext());
        JSObject r = new JSObject();
        r.put("bt", p.getBoolean("autoBT", false));
        r.put("mov", p.getBoolean("autoMov", false));
        r.put("btMac", p.getString("btMac", ""));
        r.put("btNombre", p.getString("btNombre", ""));
        r.put("permisoBT", tieneBluetooth());
        r.put("permisoMov", tieneMovimiento());
        r.put("ubicacion", tieneFina() && tieneSegundoPlano());
        return r;
    }

    @PluginMethod
    public void autoEstado(PluginCall call) {
        call.resolve(auto());
    }

    /** Los aparatos Bluetooth ya emparejados, para elegir cuál es el auto. */
    @PluginMethod
    public void dispositivosBluetooth(PluginCall call) {
        if (!tieneBluetooth()) { requestPermissionForAlias("bluetooth", call, "trasBluetooth"); return; }
        listarBluetooth(call);
    }

    @PermissionCallback
    private void trasBluetooth(PluginCall call) {
        if (!tieneBluetooth()) { call.reject("sin permiso de Bluetooth"); return; }
        listarBluetooth(call);
    }

    private void listarBluetooth(PluginCall call) {
        try {
            android.bluetooth.BluetoothManager bm = (android.bluetooth.BluetoothManager) getContext().getSystemService(Context.BLUETOOTH_SERVICE);
            android.bluetooth.BluetoothAdapter a = bm == null ? null : bm.getAdapter();
            if (a == null) { call.reject("este celular no tiene Bluetooth"); return; }
            JSArray lista = new JSArray();
            for (android.bluetooth.BluetoothDevice d : a.getBondedDevices()) {
                JSObject uno = new JSObject();
                uno.put("mac", d.getAddress());
                uno.put("nombre", d.getName() == null ? d.getAddress() : d.getName());
                lista.put(uno);
            }
            JSObject r = new JSObject();
            r.put("lista", lista);
            r.put("prendido", a.isEnabled());
            call.resolve(r);
        } catch (SecurityException e) {
            call.reject("sin permiso de Bluetooth");
        }
    }

    /** Prende o apaga cada forma de encendido automático. Guarda la dirección y el código para poder arrancar solo. */
    @PluginMethod
    public void autoConfigurar(PluginCall call) {
        boolean quiereMov = Boolean.TRUE.equals(call.getBoolean("mov", false));
        if (quiereMov && !tieneMovimiento()) { requestPermissionForAlias("movimiento", call, "trasMovimiento"); return; }
        guardarAuto(call);
    }

    @PermissionCallback
    private void trasMovimiento(PluginCall call) {
        guardarAuto(call);
    }

    private void guardarAuto(PluginCall call) {
        SharedPreferences.Editor e = UbicacionService.prefs(getContext()).edit();
        String url = call.getString("url");
        String token = call.getString("token");
        if (url != null && url.startsWith("https://") && token != null && !token.isEmpty()) e.putString("url", url).putString("token", token);
        Boolean bt = call.getBoolean("bt");
        Boolean mov = call.getBoolean("mov");
        String mac = call.getString("mac");
        if (mac != null) e.putString("btMac", mac).putString("btNombre", call.getString("nombre", mac)).remove("enBT");
        if (bt != null) e.putBoolean("autoBT", bt && tieneBluetooth()).remove("enBT");
        if (mov != null) e.putBoolean("autoMov", mov && tieneMovimiento()).remove("enMov");
        e.remove("apagarEn").apply();
        Auto.registrarMovimiento(getContext());
        call.resolve(auto());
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
            descargaId = id;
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

    /** Avance de la descarga de la versión nueva: estado (ninguna, bajando, listo, fallo), bytes y total. */
    @PluginMethod
    public void progresoActualizacion(PluginCall call) {
        JSObject r = new JSObject();
        r.put("estado", "ninguna");
        if (descargaId >= 0) {
            DownloadManager dm = (DownloadManager) getContext().getSystemService(Context.DOWNLOAD_SERVICE);
            Cursor cur = dm.query(new DownloadManager.Query().setFilterById(descargaId));
            try {
                if (cur != null && cur.moveToFirst()) {
                    int st = cur.getInt(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    r.put("estado", st == DownloadManager.STATUS_SUCCESSFUL ? "listo" : st == DownloadManager.STATUS_FAILED ? "fallo" : "bajando");
                    r.put("bytes", cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)));
                    r.put("total", cur.getLong(cur.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)));
                }
            } finally {
                if (cur != null) cur.close();
            }
        }
        call.resolve(r);
    }

    /**
     * Abre el instalador de siempre de Android con la versión ya bajada (pantalla "¿Querés actualizar esta app?",
     * se toca Actualizar). Es lo mismo que hace Ubi Ubi y anda en todos los celulares; la instalación "en silencio"
     * con PackageInstaller se probó y a veces se quedaba sin avisar, así que se sacó.
     */
    static void instalarApk(Context ctx, File archivo) {
        try {
            if (!archivo.exists() || archivo.length() < 100_000) return;
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", archivo);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(i);
        } catch (Exception e) { /* queda la notificación de descarga para tocarla */ }
    }

    /** Km que hizo el auto en cada día de Uber (los suma el servicio de ubicación con el GPS): { dias: { "AAAA-MM-DD": km } }. */
    @PluginMethod
    public void kmJornada(PluginCall call) {
        JSObject dias = new JSObject();
        for (java.util.Map.Entry<String, ?> e : UbicacionService.prefs(getContext()).getAll().entrySet()) {
            if (e.getKey().startsWith("kmm_") && e.getValue() instanceof Long) {
                dias.put(e.getKey().substring(4), Math.round(((Long) e.getValue()) / 100.0) / 10.0);   // metros a km, un decimal
            }
        }
        JSObject r = new JSObject();
        r.put("dias", dias);
        call.resolve(r);
    }

    /** Recorridos terminados que grabó el servicio (desde el momento `desde`, en milisegundos). */
    @PluginMethod
    public void recorridos(PluginCall call) {
        try {
            JSObject r = new JSObject();
            r.put("lista", Recorridos.lista(getContext(), call.getData().optLong("desde", 0)));
            call.resolve(r);
        } catch (Exception e) {
            call.reject("no se pudieron leer los recorridos");
        }
    }

    /** Nombre de la calle de un punto, con el buscador de direcciones de Android. */
    @PluginMethod
    public void direccion(final PluginCall call) {
        final Double lat = call.getDouble("lat"), lng = call.getDouble("lng");
        if (lat == null || lng == null) { call.reject("falta el punto"); return; }
        new Thread(() -> {
            String texto = "";
            try {
                java.util.List<android.location.Address> a =
                        new android.location.Geocoder(getContext(), new java.util.Locale("es", "AR")).getFromLocation(lat, lng, 1);
                if (a != null && !a.isEmpty() && a.get(0).getAddressLine(0) != null) texto = a.get(0).getAddressLine(0).split(",")[0];
            } catch (Exception e) { /* sin internet: queda sin dirección */ }
            JSObject r = new JSObject();
            r.put("texto", texto);
            call.resolve(r);
        }).start();
    }

    /** Botón "Instalar a mano" del cartel: vuelve a abrir el instalador con la versión ya bajada. */
    @PluginMethod
    public void instalarAMano(PluginCall call) {
        Context c = getContext().getApplicationContext();
        instalarApk(c, new File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "tracking-system-nueva.apk"));
        call.resolve();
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

    // ---------------------------------------------------------------------------------------------
    // Lector de capturas de Uber (mismo lector y mismos pasos que Ubi Ubi: ML Kit, en el celular).
    // El texto se interpreta en uber.js; acá solo se lee la imagen y se devuelven las líneas con su
    // posición y si cada palabra está pintada de azul (el día elegido en la barra de la semana).
    // ---------------------------------------------------------------------------------------------

    /** Abre la galería para elegir una o varias capturas; las lee y devuelve las líneas de texto. */
    @PluginMethod
    public void leerCaptura(PluginCall call) {
        Intent i;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Selector de fotos de Android: se tocan todas las que se quieran y se confirma
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(20, MediaStore.getPickImagesMaxLimit()));
        } else {
            // Celulares más viejos: selector de archivos (para elegir varias, dejar apretada una foto)
            i = new Intent(Intent.ACTION_GET_CONTENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        startActivityForResult(call, i, "capturasElegidas");
    }

    // Avance de la lectura, para que el panel muestre la barra: cuántas imágenes y cuánto va (2.5 = dos y media)
    private volatile int lecturaTotal = 0;
    private volatile double lecturaHechas = 0;

    @PluginMethod
    public void progresoLectura(PluginCall call) {
        JSObject r = new JSObject();
        r.put("total", lecturaTotal);
        r.put("hechas", lecturaHechas);
        call.resolve(r);
    }

    @ActivityCallback
    private void capturasElegidas(PluginCall call, ActivityResult resultado) {
        if (call == null) return;
        Intent datos = resultado == null ? null : resultado.getData();
        if (resultado == null || resultado.getResultCode() != android.app.Activity.RESULT_OK || datos == null) {
            JSObject vacio = new JSObject();
            vacio.put("imagenes", new JSArray());
            vacio.put("cancelado", true);
            call.resolve(vacio);
            return;
        }
        final List<Uri> uris = new ArrayList<>();
        if (datos.getClipData() != null) {
            for (int k = 0; k < datos.getClipData().getItemCount(); k++) uris.add(datos.getClipData().getItemAt(k).getUri());
        } else if (datos.getData() != null) {
            uris.add(datos.getData());
        }
        lecturaHechas = 0;
        lecturaTotal = uris.size();
        new Thread(() -> {
            TextRecognizer lector = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
            try {
                JSArray imagenes = new JSArray();
                for (Uri uri : uris) {
                    JSObject una = new JSObject();
                    una.put("lineas", leerImagen(lector, uri));
                    una.put("miniatura", miniatura(uri));
                    imagenes.put(una);
                    lecturaHechas = imagenes.length();
                }
                JSObject r = new JSObject();
                r.put("imagenes", imagenes);
                call.resolve(r);
            } catch (Throwable e) {
                call.reject("No pude leer la captura: " + e.getMessage());
            } finally {
                lector.close();
                lecturaTotal = 0;
            }
        }, "uber-ocr").start();
    }

    /** Copia chica de la imagen (JPG en base64) para mostrar cuál no tenía datos. "" si no se puede. */
    private String miniatura(Uri uri) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = getContext().getContentResolver().openInputStream(uri)) {
                android.graphics.BitmapFactory.decodeStream(in, null, o);
            }
            o.inJustDecodeBounds = false;
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= 360) o.inSampleSize *= 2;
            Bitmap b;
            try (InputStream in = getContext().getContentResolver().openInputStream(uri)) {
                b = android.graphics.BitmapFactory.decodeStream(in, null, o);
            }
            if (b == null) return "";
            java.io.ByteArrayOutputStream sale = new java.io.ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 70, sale);
            b.recycle();
            return android.util.Base64.encodeToString(sale.toByteArray(), android.util.Base64.NO_WRAP);
        } catch (Throwable e) {
            return "";
        }
    }

    /** Lee una imagen por franjas de 2000 px (como Ubi Ubi) y arma las líneas con su posición. */
    private JSArray leerImagen(TextRecognizer lector, Uri uri) throws Exception {
        JSArray lineas = new JSArray();
        BitmapRegionDecoder region;
        try (InputStream in = getContext().getContentResolver().openInputStream(uri)) {
            region = BitmapRegionDecoder.newInstance(in, false);
        }
        if (region == null) throw new Exception("imagen no válida");
        try {
            int y = 0;
            while (true) {
                int fin = Math.min(y + 2000, region.getHeight());
                Bitmap trozo = region.decodeRegion(new Rect(0, y, region.getWidth(), fin), null);
                float escala = trozo.getWidth() >= 900 ? 1f : 1080f / trozo.getWidth();
                Bitmap usar = escala != 1f
                    ? Bitmap.createScaledBitmap(trozo, 1080, (int) (trozo.getHeight() * escala), true)
                    : trozo;
                Text texto = Tasks.await(lector.process(InputImage.fromBitmap(usar, 0)));
                int desde = y != 0 ? y + 120 : 0;                       // el margen de arriba lo cubre la franja anterior
                int hasta = fin != region.getHeight() ? fin - 120 : region.getHeight();
                for (Text.TextBlock bloque : texto.getTextBlocks()) {
                    for (Text.Line linea : bloque.getLines()) {
                        Rect caja = linea.getBoundingBox();
                        if (caja == null) continue;
                        int centro = y + (int) (caja.centerY() / escala);
                        if (centro < desde || centro >= hasta) continue;
                        JSArray palabras = new JSArray();
                        for (Text.Element el : linea.getElements()) {
                            Rect c = el.getBoundingBox();
                            if (c == null) continue;
                            palabras.put(caja(el.getText(), c, y, escala, esAzul(usar, c)));
                        }
                        lineas.put(caja(linea.getText(), caja, y, escala, false, palabras));
                    }
                }
                if (usar != trozo) usar.recycle();
                trozo.recycle();
                if (fin == region.getHeight()) break;
                // capturas largas: también avanza por pedazos
                lecturaHechas = Math.floor(lecturaHechas) + Math.min(0.95, (double) fin / region.getHeight());
                y = fin - 240;
            }
        } finally {
            region.recycle();
        }
        return lineas;
    }

    private JSObject caja(String texto, Rect c, int y, float escala, boolean azul) throws Exception {
        return caja(texto, c, y, escala, azul, null);
    }

    private JSObject caja(String texto, Rect c, int y, float escala, boolean azul, JSArray palabras) throws Exception {
        JSObject o = new JSObject();
        o.put("text", texto);
        o.put("left", (int) (c.left / escala));
        o.put("top", y + (int) (c.top / escala));
        o.put("right", (int) (c.right / escala));
        o.put("bottom", y + (int) (c.bottom / escala));
        o.put("blue", azul);
        o.put("words", palabras == null ? new JSArray() : palabras);
        return o;
    }

    /** Igual que Ubi Ubi: una palabra es "azul" si más de 8 puntos (mirando de a 2 px) son azules. */
    private boolean esAzul(Bitmap b, Rect r) {
        int cuenta = 0;
        int x0 = Math.max(r.left, 0), x1 = Math.min(r.right, b.getWidth());
        int y0 = Math.max(r.top, 0), y1 = Math.min(r.bottom, b.getHeight());
        for (int x = x0; x < x1; x += 2) {
            for (int yy = y0; yy < y1; yy += 2) {
                int p = b.getPixel(x, yy);
                if (Color.blue(p) > 170 && Color.red(p) < 130 && (Color.blue(p) - Color.green(p)) > 60) cuenta++;
            }
        }
        return cuenta > 8;
    }
}
