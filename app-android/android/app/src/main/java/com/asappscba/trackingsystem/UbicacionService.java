package com.asappscba.trackingsystem;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Calendar;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Servicio en primer plano (con el aviso fijo en la barra): mientras está prendido manda la ubicación
 * del auto cada ~10 segundos a la función `ubicacion` de Supabase, con el código secreto del chofer.
 * El pasajero nunca ve esa ubicación: la base solo contesta cerca / lejos.
 */
public class UbicacionService extends Service implements LocationListener {

    static final String PREFS = "ubicacion";
    static final String CANAL = "ubicacion_auto";
    static final int ID_AVISO = 4101;
    static final long CADA_MS = 10_000;
    private static final String PUENTE = "https://asappscba.com/monitoreoqr/puente.php/functions/v1/ubicacion";
    private static final long PUENTE_MS = 5 * 60_000;
    private static volatile long puenteHasta = 0;

    /** Para que el panel sepa si el servicio está andando. */
    static volatile boolean corriendo = false;

    private LocationManager lm;
    private ExecutorService envios;
    private long ultimoEnvioReloj = 0;
    private Location ultimoPuntoKm = null;       // último punto que se usó para sumar km
    private Recorridos recorridos;
    private final Handler reloj = new Handler(Looper.getMainLooper());
    private final Runnable cadaMedioMinuto = new Runnable() {
        @Override public void run() {
            recorridos.revisar();                // cierra el recorrido si el auto lleva 5 minutos quieto
            if (tocaApagar()) return;
            reloj.postDelayed(this, 30_000);
        }
    };

    /** "Auto encendido": si hace rato que se bajó del auto, se apaga solo. */
    private boolean tocaApagar() {
        SharedPreferences p = prefs(this);
        long cuando = p.getLong("apagarEn", 0L);
        if (cuando == 0L || System.currentTimeMillis() < cuando) return false;
        p.edit().remove("apagarEn").putBoolean("activo", false).apply();
        stopSelf();
        return true;
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        envios = Executors.newSingleThreadExecutor();
        recorridos = new Recorridos(this);
        reloj.postDelayed(cadaMedioMinuto, 30_000);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        SharedPreferences p = prefs(this);
        if (!p.getBoolean("activo", false)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification aviso = armarAviso();
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(ID_AVISO, aviso, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            } else {
                startForeground(ID_AVISO, aviso);
            }
        } catch (Exception e) {
            // Sin permiso de ubicación (o Android no deja arrancar desde acá): no hacemos nada raro.
            p.edit().putInt("ultimoCodigo", -2).apply();
            stopSelf();
            return START_NOT_STICKY;
        }
        escuchar();
        corriendo = true;
        return START_STICKY;
    }

    private Notification armarAviso() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel canal = new NotificationChannel(CANAL, "Ubicación del auto", NotificationManager.IMPORTANCE_LOW);
            canal.setDescription("Aviso fijo mientras la app manda la ubicación del auto");
            canal.setShowBadge(false);
            nm.createNotificationChannel(canal);
        }
        Intent abrir = getPackageManager().getLaunchIntentForPackage(getPackageName());
        PendingIntent pi = abrir == null ? null : PendingIntent.getActivity(
                this, 0, abrir, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CANAL)
                : new Notification.Builder(this);
        b.setContentTitle("TRACKING SYSTEM")
                .setContentText("Monitoreo activo · enviando la ubicación del auto")
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setOngoing(true)
                .setOnlyAlertOnce(true);
        if (pi != null) b.setContentIntent(pi);
        return b.build();
    }

    private void escuchar() {
        try {
            lm.removeUpdates(this);
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5_000, 0f, this, Looper.getMainLooper());
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 10_000, 0f, this, Looper.getMainLooper());
            }
        } catch (SecurityException e) {
            prefs(this).edit().putInt("ultimoCodigo", -2).apply();
            stopSelf();
        }
    }

    @Override
    public void onLocationChanged(Location l) {
        if (l == null) return;
        if (l.hasAccuracy() && l.getAccuracy() > 200f) return;                 // lectura muy mala: la ignoramos
        if (System.currentTimeMillis() - l.getTime() > 60_000) return;          // lectura vieja
        sumarKm(l);
        recorridos.punto(l);
        // Por movimiento, Android a veces avisa "bajaste" con el auto andando: si sigue a más de 15 km/h, se posterga
        SharedPreferences p = prefs(this);
        if (p.getBoolean("autoMov", false) && p.getLong("apagarEn", 0L) > 0L && l.hasSpeed() && l.getSpeed() > 4f) {
            p.edit().putLong("apagarEn", System.currentTimeMillis() + Auto.ESPERA_APAGAR_MS).apply();
        }
        if (tocaApagar()) return;
        long ahora = SystemClock.elapsedRealtime();
        if (ahora - ultimoEnvioReloj < CADA_MS - 1_000) return;                 // no mandar más seguido que cada ~10 s
        ultimoEnvioReloj = ahora;
        enviar(l);
    }

    /** "Día de Uber": arranca a las 4 de la mañana (igual que en uber.js). Formato AAAA-MM-DD. */
    static String diaDeUber() {
        Calendar c = Calendar.getInstance();
        c.add(Calendar.HOUR_OF_DAY, -4);
        return String.format(Locale.US, "%04d-%02d-%02d", c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH));
    }

    /**
     * Suma los km que hace el auto con el GPS, por día de Uber (se guardan en metros en las preferencias, clave
     * "kmm_AAAA-MM-DD"). Se ignoran las lecturas de la red (poco precisas), las de más de 35 m de error, los
     * movimientos más chicos que el temblor del GPS, los saltos imposibles y los cortes de señal largos.
     */
    private void sumarKm(Location l) {
        if (!LocationManager.GPS_PROVIDER.equals(l.getProvider())) return;
        if (!l.hasAccuracy() || l.getAccuracy() > 35f) return;
        Location a = ultimoPuntoKm;
        if (a == null) { ultimoPuntoKm = new Location(l); return; }
        long dt = l.getTime() - a.getTime();
        if (dt <= 0) return;
        if (dt > 5 * 60_000) { ultimoPuntoKm = new Location(l); return; }          // hubo un corte: no se unen los dos puntos
        float d = a.distanceTo(l);
        if (d < Math.max(15f, Math.max(a.getAccuracy(), l.getAccuracy()))) return;  // es temblor del GPS, no movimiento
        ultimoPuntoKm = new Location(l);
        if (d / (dt / 1000f) > 55f) return;                                         // más de ~200 km/h: salto del GPS
        SharedPreferences p = prefs(this);
        String clave = "kmm_" + diaDeUber();
        p.edit().putLong(clave, p.getLong(clave, 0L) + Math.round(d)).apply();
    }

    private void enviar(final Location l) {
        final SharedPreferences p = prefs(this);
        final String base = p.getString("url", "");
        final String token = p.getString("token", "");
        if (!base.startsWith("https://") || token.isEmpty()) return;
        envios.execute(() -> {
            // Si los envíos se atrasaron (red caída), los puntos viejos ya no sirven: no se hace cola con ellos
            if (System.currentTimeMillis() - l.getTime() > 60_000) return;
            int codigo = -1;
            String motivo = "";
            boolean viaPuente = System.currentTimeMillis() < puenteHasta;
            try {
                String datos = "id=" + URLEncoder.encode(token, "UTF-8")
                        + "&lat=" + String.format(Locale.US, "%.7f", l.getLatitude())
                        + "&lon=" + String.format(Locale.US, "%.7f", l.getLongitude())
                        + "&accuracy=" + String.format(Locale.US, "%.0f", l.hasAccuracy() ? l.getAccuracy() : 0f)
                        + "&timestamp=" + (l.getTime() / 1000);
                try {
                    codigo = mandar(base, datos, viaPuente);
                } catch (Exception primero) {
                    // La red no llega por ese camino (ej. Personal no llega a Supabase): se prueba el otro
                    motivo = motivoDe(primero, base, token);
                    codigo = mandar(base, datos, !viaPuente);
                    viaPuente = !viaPuente;
                    puenteHasta = viaPuente ? System.currentTimeMillis() + PUENTE_MS : 0L;
                    motivo = "";
                }
            } catch (Exception e) {
                codigo = -1; // sin internet o sin respuesta: la próxima lectura lo vuelve a intentar
                if (motivo.isEmpty()) motivo = motivoDe(e, base, token);
            }
            SharedPreferences.Editor ed = p.edit().putInt("ultimoCodigo", codigo).putString("ultimoError", motivo);
            if (codigo >= 200 && codigo < 300) ed.putLong("ultimoEnvio", System.currentTimeMillis()).putBoolean("viaPuente", viaPuente);
            ed.apply();
        });
    }

    /** Manda la posición directo a Supabase o por el puente del dominio propio (por POST: así el código no queda en la dirección). */
    private static int mandar(String base, String datos, boolean porPuente) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(porPuente ? PUENTE : base + "?" + datos).openConnection();
        try {
            c.setConnectTimeout(10_000);
            c.setReadTimeout(porPuente ? 30_000 : 10_000);
            if (porPuente) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                try (OutputStream salida = c.getOutputStream()) {
                    salida.write(datos.getBytes("UTF-8"));
                }
            } else {
                c.setRequestMethod("GET");
            }
            return c.getResponseCode();
        } finally {
            c.disconnect();
        }
    }

    /** Para mostrar en el panel por qué falló: tipo de error, mensaje y a qué direcciones resuelve el servidor. */
    private static String motivoDe(Exception e, String base, String token) {
        String texto = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
        texto = texto.replace(token, "…").replaceAll("\\?\\S*", "");     // nunca mostrar el código secreto
        StringBuilder direcciones = new StringBuilder();
        try {
            for (InetAddress a : InetAddress.getAllByName(new URL(base).getHost())) {
                if (direcciones.length() > 0) direcciones.append(", ");
                direcciones.append(a.getHostAddress());
            }
        } catch (Exception x) {
            direcciones.append("no se pudo averiguar");
        }
        return texto + " · direcciones: " + direcciones;
    }

    @Override public void onProviderEnabled(String proveedor) { escuchar(); }
    @Override public void onProviderDisabled(String proveedor) { }
    @Override public void onStatusChanged(String proveedor, int estado, Bundle extras) { }

    @Override
    public void onDestroy() {
        corriendo = false;
        reloj.removeCallbacks(cadaMedioMinuto);
        recorridos.guardar();
        try { lm.removeUpdates(this); } catch (Exception e) { /* ya estaba apagado */ }
        envios.shutdown();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
