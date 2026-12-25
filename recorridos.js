/*
 * Cuentas de los recorridos (sin pantalla, así se pueden probar solas).
 * Un recorrido: { inicio: ms, fin: ms, puntos: [[lat, lng, seg desde el inicio, metros acumulados, km/h máx], ...] }
 */
(function (raiz) {
  "use strict";

  // Hora de un viaje de Uber en milisegundos. El "día de Uber" cambia a las 4 AM: la 1:30 es del día siguiente.
  function momento(dia, hora) {
    var d = String(dia).split("-").map(Number), h = String(hora).split(":").map(Number);
    return new Date(d[0], d[1] - 1, d[2] + (h[0] < 4 ? 1 : 0), h[0], h[1] || 0).getTime();
  }

  // Uber da la hora en que se aceptó el viaje, no cuándo subió el pasajero: al último se le suman unos minutos fijos.
  var MARGEN_FINAL_MS = 10 * 60000;

  // Desde que empieza el primer viaje del día hasta 10 minutos después de que termina el último. null si no hay viajes.
  function ventana(viajes) {
    var desde = Infinity, hasta = -Infinity;
    (viajes || []).forEach(function (v) {
      if (!/^\d{1,2}:\d{2}/.test(v.hora || "")) return;
      var t = momento(v.dia, v.hora);
      desde = Math.min(desde, t);
      hasta = Math.max(hasta, t + (Number(v.segundos) || 0) * 1000);
    });
    return hasta >= desde ? { desde: desde, hasta: hasta + MARGEN_FINAL_MS } : null;
  }

  // La parte del recorrido que cae entre `desde` y `hasta` (null si no queda nada).
  function recortar(r, desde, hasta) {
    var p = r.puntos || [];
    var dentro = function (x) { var t = r.inicio + x[2] * 1000; return t >= desde && t <= hasta; };
    var a = -1, b = -1;
    for (var i = 0; i < p.length; i++) if (dentro(p[i])) { if (a < 0) a = i; b = i; }
    if (a < 0 || b <= a) return null;
    return medir(r.inicio, p.slice(a, b + 1));
  }

  function medir(inicio, p) {
    var primero = p[0], ultimo = p[p.length - 1], max = 0;
    for (var i = 1; i < p.length; i++) max = Math.max(max, p[i][4] || 0);
    var segundos = ultimo[2] - primero[2], metros = Math.max(0, ultimo[3] - primero[3]);
    return { desde: inicio + primero[2] * 1000, hasta: inicio + ultimo[2] * 1000, segundos: segundos, metros: metros,
             promedio: segundos > 0 ? metros / segundos * 3.6 : 0, maxima: max, puntos: p };
  }

  // Lo que se muestra de un día. Con viajes de Uber: solo la parte dentro del horario; lo de afuera es particular.
  // Sin viajes cargados: los recorridos del día de Uber enteros (todavía no se puede separar).
  function delDia(dia, viajes, recorridos) {
    var v = ventana(viajes), sale = [], particular = 0, km = 0;
    var comienzo = momento(dia, "04:00"), final = comienzo + 86400000;
    (recorridos || []).forEach(function (r) {
      if (!r.puntos || r.puntos.length < 2) return;
      var total = medir(r.inicio, r.puntos), tramo;
      if (v) {
        if (r.fin < v.desde || r.inicio > v.hasta) { if (r.inicio >= comienzo && r.inicio < final) particular += total.metros; return; }
        tramo = recortar(r, v.desde, v.hasta);
        if (r.inicio >= comienzo && r.inicio < final) particular += total.metros - (tramo ? tramo.metros : 0);
      } else {
        if (r.inicio < comienzo || r.inicio >= final) return;
        tramo = total;
      }
      if (!tramo || tramo.metros < 1) return;
      tramo.original = r.inicio;
      km += tramo.metros / 1000;
      sale.push(tramo);
    });
    sale.sort(function (a, b) { return a.desde - b.desde; });
    return { lista: sale, km: km, kmParticular: particular / 1000, conUber: !!v };
  }

  var api = { momento: momento, ventana: ventana, recortar: recortar, delDia: delDia };
  if (typeof module !== "undefined") module.exports = api; else raiz.REC = api;
})(typeof window !== "undefined" ? window : this);
