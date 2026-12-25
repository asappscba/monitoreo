package com.asappscba.trackingsystem;

import android.content.Context;
import android.location.Location;
import android.location.LocationManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Graba los recorridos solo, con las mismas reglas que Ubi Ubi: arranca cuando el auto se alejó 120 m de donde
 * estaba quieto y se cierra a los 5 minutos sin moverse. La hora de llegada es la de cuando quedó quieto.
 * Cada recorrido terminado queda en un archivo (recorridos/<inicio>.json). Los puntos son
 * [lat, lng, segundos desde el inicio, metros acumulados, velocidad máxima (km/h) desde el punto anterior].
 */
class Recorridos {

    private static final float ALEJARSE_QUIETO_M = 30f;      // menos que esto: sigue quieto en el mismo lugar
    private static final float ARRANQUE_M = 120f;
    private static final float AVANCE_M = 8f;
    private static final float PUNTO_M = 25f;
    private static final long FIN_MS = 5 * 60_000;
    private static final double MIN_METROS = 500;
    private static final double MIN_SEGUNDOS = 120;
    private static final double MIN_PROMEDIO_MS = 2.5;
    private static final long GUARDAR_DIAS = 60;
    private static final String BORRADOR = "en_curso.json";

    private final Context ctx;
    private Location ancla;
    private long quietoDesde;

    // recorrido en curso (null si no hay)
    private JSONArray puntos;
    private long inicio, ultimoMov, ultimoEn;
    private double metros, ultLat, ultLng, rutaLat, rutaLng, finLat, finLng, finMetros, vmaxTramo;
    private int sinGuardar;

    Recorridos(Context c) {
        ctx = c.getApplicationContext();
        recuperar();
    }

    static File carpeta(Context c) {
        File d = new File(c.getFilesDir(), "recorridos");
        d.mkdirs();
        return d;
    }

    void punto(Location l) {
        if (!LocationManager.GPS_PROVIDER.equals(l.getProvider()) || !l.hasAccuracy()) return;
        long ahora = l.getTime();
        if (puntos != null && ahora - ultimoMov >= FIN_MS) cerrar();    // estuvo quieto (o sin señal) 5 minutos
        if (puntos != null) seguir(l, ahora); else esperar(l, ahora);
    }

    /** Lo llama el servicio cada tanto: cierra el recorrido aunque el GPS no mande nada. */
    void revisar() {
        if (puntos != null && System.currentTimeMillis() - ultimoMov >= FIN_MS) cerrar();
    }

    private void esperar(Location l, long ahora) {
        if (ancla != null && l.distanceTo(ancla) >= ALEJARSE_QUIETO_M) {
            float d = l.distanceTo(ancla);
            if (d >= ARRANQUE_M && l.getAccuracy() <= 100f) {
                puntos = new JSONArray();
                inicio = quietoDesde;
                if (ahora - inicio > 2 * 60_000) inicio = ahora - 60_000;   // hubo un corte: no inventar horas de más
                metros = d; finMetros = d; vmaxTramo = velocidadDe(l);
                ultLat = rutaLat = finLat = l.getLatitude();
                ultLng = rutaLng = finLng = l.getLongitude();
                ultimoEn = ultimoMov = ahora;
                anotar(ancla.getLatitude(), ancla.getLongitude(), inicio, 0);
                anotar(l.getLatitude(), l.getLongitude(), ahora, d);
                ancla = null;
                guardar();
            }
            return;
        }
        ancla = new Location(l);
        quietoDesde = ahora;
    }

    private void seguir(Location l, long ahora) {
        if (l.getAccuracy() > 50f) return;
        float[] r = new float[1];
        Location.distanceBetween(ultLat, ultLng, l.getLatitude(), l.getLongitude(), r);
        float d = r[0];
        double seg = (ahora - ultimoEn) / 1000.0;
        double v = velocidadDe(l);
        if (v <= 0 && !l.hasSpeed() && d >= AVANCE_M && seg >= 1 && seg <= 30) v = d / seg;
        if (v > 70) v = 0;                                   // salto del GPS
        vmaxTramo = Math.max(vmaxTramo, v);
        if (d >= AVANCE_M) {
            metros += d;
            ultLat = l.getLatitude(); ultLng = l.getLongitude(); ultimoEn = ahora;
        }
        if (v >= 2 || d >= ALEJARSE_QUIETO_M) {
            ultimoMov = ahora;
            finLat = l.getLatitude(); finLng = l.getLongitude(); finMetros = metros;
            Location.distanceBetween(rutaLat, rutaLng, finLat, finLng, r);
            if (r[0] >= PUNTO_M) {
                anotar(finLat, finLng, ahora, metros);
                rutaLat = finLat; rutaLng = finLng;
                if (++sinGuardar >= 15) guardar();
            }
        }
    }

    private static double velocidadDe(Location l) {
        if (!l.hasSpeed() || l.getAccuracy() > 40f) return 0;
        if (android.os.Build.VERSION.SDK_INT >= 26 && l.hasSpeedAccuracy() && l.getSpeedAccuracyMetersPerSecond() >= 3f) return 0;
        return l.getSpeed() > 70 ? 0 : l.getSpeed();
    }

    private void anotar(double lat, double lng, long hora, double m) {
        JSONArray p = new JSONArray();
        try {
            p.put(Math.round(lat * 1e5) / 1e5).put(Math.round(lng * 1e5) / 1e5)
             .put(Math.max(0, (hora - inicio) / 1000)).put(Math.round(m)).put(Math.round(vmaxTramo * 3.6));
        } catch (Exception e) { return; }
        puntos.put(p);
        vmaxTramo = 0;
    }

    /** El recorrido como está ahora, cortado en el momento en que quedó quieto. null si es demasiado corto. */
    private JSONObject armar() {
        double seg = (ultimoMov - inicio) / 1000.0;
        if (finMetros < MIN_METROS || seg < MIN_SEGUNDOS || finMetros / seg < MIN_PROMEDIO_MS) return null;
        try {
            JSONArray ps = new JSONArray();
            for (int i = 0; i < puntos.length(); i++) ps.put(puntos.getJSONArray(i));
            JSONArray ultimo = ps.getJSONArray(ps.length() - 1);
            long finSeg = (ultimoMov - inicio) / 1000;
            if (ultimo.getLong(2) < finSeg) {
                ps.put(new JSONArray().put(Math.round(finLat * 1e5) / 1e5).put(Math.round(finLng * 1e5) / 1e5)
                        .put(finSeg).put(Math.round(finMetros)).put(Math.round(vmaxTramo * 3.6)));
            }
            return new JSONObject().put("inicio", inicio).put("fin", ultimoMov).put("puntos", ps);
        } catch (Exception e) {
            return null;
        }
    }

    private void cerrar() {
        JSONObject r = armar();
        if (r != null) escribir(new File(carpeta(ctx), inicio + ".json"), r.toString());
        puntos = null;
        ancla = null;
        new File(carpeta(ctx), BORRADOR).delete();
        limpiarViejos();
    }

    void guardar() {
        if (puntos == null) return;
        sinGuardar = 0;
        try {
            JSONObject b = new JSONObject();
            b.put("inicio", inicio).put("ultimoMov", ultimoMov).put("ultimoEn", ultimoEn).put("metros", metros)
             .put("ultLat", ultLat).put("ultLng", ultLng).put("rutaLat", rutaLat).put("rutaLng", rutaLng)
             .put("finLat", finLat).put("finLng", finLng).put("finMetros", finMetros).put("puntos", puntos);
            escribir(new File(carpeta(ctx), BORRADOR), b.toString());
        } catch (Exception e) { /* se vuelve a intentar con el próximo punto */ }
    }

    private void recuperar() {
        try {
            String t = leer(new File(carpeta(ctx), BORRADOR));
            if (t == null) return;
            JSONObject b = new JSONObject(t);
            inicio = b.getLong("inicio"); ultimoMov = b.getLong("ultimoMov"); ultimoEn = b.getLong("ultimoEn");
            metros = b.getDouble("metros"); ultLat = b.getDouble("ultLat"); ultLng = b.getDouble("ultLng");
            rutaLat = b.getDouble("rutaLat"); rutaLng = b.getDouble("rutaLng");
            finLat = b.getDouble("finLat"); finLng = b.getDouble("finLng"); finMetros = b.getDouble("finMetros");
            puntos = b.getJSONArray("puntos");
            revisar();
        } catch (Exception e) {
            puntos = null;
        }
    }

    private void limpiarViejos() {
        File[] todos = carpeta(ctx).listFiles();
        if (todos == null) return;
        long limite = System.currentTimeMillis() - GUARDAR_DIAS * 86_400_000L;
        for (File f : todos) if (f.lastModified() < limite) f.delete();
    }

    /** Los recorridos terminados que hay guardados en el celular y que terminaron después de `desde`. */
    static JSONArray lista(Context c, long desde) {
        JSONArray sale = new JSONArray();
        File[] todos = carpeta(c).listFiles();
        if (todos == null) return sale;
        for (File f : todos) {
            if (f.getName().equals(BORRADOR) || !f.getName().endsWith(".json")) continue;
            try {
                JSONObject r = new JSONObject(leer(f));
                if (r.getLong("fin") >= desde) sale.put(r);
            } catch (Exception e) { /* archivo roto: se saltea */ }
        }
        return sale;
    }

    private static void escribir(File f, String texto) {
        File tmp = new File(f.getPath() + ".tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(texto.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            return;
        }
        tmp.renameTo(f);
    }

    private static String leer(File f) {
        if (!f.exists()) return null;
        try (FileInputStream i = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = 0, leido;
            while (n < b.length && (leido = i.read(b, n, b.length - n)) > 0) n += leido;
            return new String(b, 0, n, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }
}
