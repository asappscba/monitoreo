/* uber.js · Lector de capturas de la app de Uber (métricas del chofer)
 *
 * Es la misma lógica de lectura que usa Ubi Ubi (UberParser), pasada a JavaScript, para que las
 * mismas capturas den los mismos números. El texto de la imagen lo lee la app de Android con el
 * lector de Google (ML Kit) y manda acá las líneas con su posición; este archivo las interpreta.
 *
 * Entrada de UBER.leer(lineas, hoy):
 *   lineas = [{ text, left, top, right, bottom, blue, words: [{text,left,top,right,bottom,blue}] }]
 *   hoy    = Date (por defecto, el "día de Uber" de ahora: el día cambia a las 4 de la mañana)
 * Salida: { viajes, incentivos, resumenes }   (fechas como "AAAA-MM-DD")
 */
(function (raiz) {
  "use strict";

  var MESES = ["ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sep", "oct", "nov", "dic"];
  var DIAS_SEM = ["lun", "mar", "mi", "jue", "vie", "s", "dom"];

  // Las expresiones son las de Ubi Ubi. El lector a veces confunde letras con números
  // (o→0, l/i/|→1, s/$/5), por eso aparecen en los patrones.
  var RE_ENCABEZADO = /\b(lun|mar|mi[eé]|jue|vie|s[aá]b|dom)\.?\s*,?\s*(\d{1,2})\s+de\s+(ene|feb|mar|abr|may|jun|jul|ago|sep|set|oct|nov|dic)/;
  var RE_DINERO = /ar[s$5]\s*((?:\d|l(?=[\d.,]))(?:[\d.,ol]|(?<=[.,]) )*(?: [0o]{2}\b)?)/;
  var RE_HORA = /\b([\dl]{1,2}):([\dilo]{2})\s*([ap])\s*\.?\s*n?m\b/;
  var RE_MINUTOS = /(\d[\dil|o]*|(?<![a-z])[il|][\dil|o]*)\s*min.{0,6}?(\d[\dil|o]*|(?<![a-z])[il|o][\dil|o]*|(?<=min)[il|])\s*se[a-z9]/;
  var RE_KM = /(\d[\dil|o]*(?:[.,][\dil|o]+)?|(?<![a-z])[il|o][\dil|o]*[.,][\dil|o]+|(?<![a-z])[il|][\dil|o]{2}(?=\s*km))\s*k(?:m|n|\b)/;
  // (en JavaScript \b no cuenta la é de "mié" ni la á de "sáb" como letra; en Android sí, por eso este final)
  var RE_DIA_SEMANA = /\b(lun|mar|mi[eé]|jue|vie|s[aá]b|dom)(?![\w\u00e0-\u00ff])/;
  var RE_RANGO_SEMANA = /(\d{1,2})\s*(ene|feb|mar|abr|may|jun|jul|ago|sep|set|oct|nov|dic)\w*\.?\s*[-–—]/;

  // ---------- fechas (se trabaja con "AAAA-MM-DD" y Date en UTC para no depender del huso) ----------
  function aFecha(y, m, d) { return new Date(Date.UTC(y, m - 1, d)); }
  function texto(f) { return f.toISOString().slice(0, 10); }
  function sumarDias(f, n) { return new Date(f.getTime() + n * 86400000); }
  function diaDeUber(ms) {                // el "día de Uber" arranca a las 4 de la mañana
    var d = new Date((ms === undefined ? Date.now() : ms) - 4 * 3600000);
    return aFecha(d.getFullYear(), d.getMonth() + 1, d.getDate());
  }

  function fecha(dia, mes, hoy) {
    if (mes < 1 || mes > 12 || dia < 1 || dia > 31) return null;
    var f = aFecha(hoy.getUTCFullYear(), mes, dia);
    if (f.getUTCMonth() !== mes - 1) return null;         // 31 de febrero, etc.
    if (f.getTime() > sumarDias(hoy, 1).getTime()) f = aFecha(hoy.getUTCFullYear() - 1, mes, dia);
    return f;
  }

  // ---------- números ----------
  function digitos(s) { return s.replace(/i/g, "1").replace(/l/g, "1").replace(/\|/g, "1").replace(/o/g, "0"); }
  function soloDigitos(s) { return s.replace(/\D/g, ""); }
  function aNumero(s) { var n = parseFloat(s); return isNaN(n) ? null : n; }

  function importe(s) {
    var t = s.replace(/o/g, "0").replace(/l/g, "1").replace(/ /g, "").replace(/[.,]+$/, "");
    var n = aNumero(soloDigitos(t));
    if (n === null) return null;
    var dosDec = /[.,]\d{2}$/.test(t);
    var enCentavos = /[.,]\d{5}$/.test(t) || (/^\d{3,}00$/.test(t) && t.length >= 5);
    return (dosDec || enCentavos) ? n / 100 : n;
  }

  function distancia(s, segundos) {
    var partes = s.split(/[.,]/);
    if (partes.length !== 1) {
      var dec = partes[1].length <= 2 ? digitos(partes[1]) : soloDigitos(partes[1]);
      var v = aNumero(digitos(partes[0]) + "." + dec);
      if (v === null) return null;
      var absurdo = segundos > 0 && (3600 * v / segundos) > 130;   // más de 130 km/h: el lector leyó mal
      if (!absurdo || partes[0].indexOf("1l") !== 0) return v;
      return Math.round((v - 10) * 100) / 100;
    }
    var d = digitos(s);
    if (d.length < 3) return null;
    // a veces el punto se lee como una ele ("11l73" es 11.73): si así daría una velocidad imposible, era el punto
    if (/^.+[il|].{2}$/.test(s) && segundos > 0 && (3600 * aNumero(d) / 100 / segundos) > 130) d = digitos(s.slice(0, -3)) + digitos(s.slice(-2));
    var n = aNumero(d);
    return n === null ? null : n / 100;
  }

  function dinero(fila) {
    var m = RE_DINERO.exec(fila);
    return m ? importe(m[1]) : null;
  }

  // ---------- filas: junta las líneas que están a la misma altura ----------
  function filas(lineas) {
    var orden = lineas.slice().sort(function (a, b) { return (a.top + a.bottom) - (b.top + b.bottom); });
    var grupos = [];
    orden.forEach(function (l) {
      var ult = grupos.length ? grupos[grupos.length - 1] : null;
      var primero = ult ? ult[0] : null;
      var cy = Math.trunc((l.top + l.bottom) / 2);
      if (!primero || Math.abs(cy - Math.trunc((primero.top + primero.bottom) / 2)) >= (primero.bottom - primero.top) * 0.5) {
        grupos.push([l]);
      } else {
        ult.push(l);
      }
    });
    return grupos.map(function (g) {
      return g.slice().sort(function (a, b) { return a.left - b.left; }).map(function (l) { return l.text; }).join(" ").toLowerCase();
    });
  }

  // ---------- qué día de la semana tocó el chofer (se ve en azul en la barra de la semana) ----------
  function diaElegido(lineas, hoy) {
    var palabras = [];
    lineas.forEach(function (l) { (l.words && l.words.length ? l.words : [l]).forEach(function (w) { palabras.push(w); }); });
    var azul = null;
    for (var i = 0; i < palabras.length; i++) {
      if (palabras[i].blue && RE_DIA_SEMANA.test(palabras[i].text.toLowerCase())) { azul = palabras[i]; break; }
    }
    if (!azul) return null;
    var dia = RE_DIA_SEMANA.exec(azul.text.toLowerCase())[0];
    var rango = RE_RANGO_SEMANA.exec(filas(lineas).join(" "));
    var inicio = rango ? fecha(parseInt(rango[1], 10), MESES.indexOf(rango[2].replace("set", "sep")) + 1, hoy) : null;
    if (!inicio) {
      // sin rango de semana: busca el número del día arriba de la letra azul
      var alto = azul.bottom - azul.top;
      for (var j = 0; j < palabras.length; j++) {
        var w = palabras[j];
        var m = /^(\d{1,2})\b/.exec(w.text.trim());
        if (!m) continue;
        if (Math.abs((w.left + w.right) - (azul.left + azul.right)) >= 120) continue;
        var dy = azul.top - w.top;
        if (dy < 0 || dy > alto * 3) continue;
        var n = parseInt(m[1], 10);
        for (var k = 0; k <= 45; k++) {
          var cand = sumarDias(hoy, -k);
          if (cand.getUTCDate() === n) return cand;
        }
        return null;
      }
      return null;
    }
    var pos = -1;
    for (var p = 0; p < DIAS_SEM.length; p++) { if (dia.indexOf(DIAS_SEM[p]) === 0) { pos = p; break; } }
    var iso = pos + 1;                    // lunes = 1 ... domingo = 7
    for (var q = 0; q < 7; q++) {
      var c = sumarDias(inicio, q);
      var dow = c.getUTCDay() === 0 ? 7 : c.getUTCDay();
      if (dow === iso) return c;
    }
    return null;
  }

  // ---------- resumen de un día (pantalla "Ganancias" de Uber) ----------
  function despues(rows, clave) {
    var i = -1;
    for (var k = 0; k < rows.length; k++) { if (rows[k].indexOf(clave) >= 0) { i = k; break; } }
    if (i < 0) return null;
    var m = dinero(rows[i]);
    if (m !== null) return m;
    return i + 1 < rows.length ? dinero(rows[i + 1]) : null;
  }

  function resumenDelDia(lineas, rows, hoy) {
    var cm = /(\d+)\s*h\s*(\d+)\s*m\b[ \t]*(\d+)?/.exec(rows.join("\n"));
    var conectado = cm ? parseInt(cm[1], 10) * 60 + parseInt(cm[2], 10) : 0;
    if (conectado > 1440) return null;
    var total = despues(rows, "ganancias totales");
    if (total === null) return null;
    var neta = despues(rows, "tarifa neta");
    var inc = despues(rows, "incentivos");
    var d = diaElegido(lineas, hoy);
    return {
      dia: d ? texto(d) : null,
      total: total,
      neta: neta === null ? total : neta,
      incentivos: inc === null ? 0 : inc,
      conectado_min: conectado,
      viajes: cm && cm[3] ? parseInt(cm[3], 10) : 0
    };
  }

  // ---------- resumen de la SEMANA (misma pantalla, con la semana entera) ----------
  // Es semanal si suma más de 24 h conectado, o si el total de arriba supera al tope del gráfico
  // (en la semana el tope es el mejor día; en un día, el total nunca pasa el tope).
  function resumenDeSemana(lineas, rows, hoy) {
    var rango = RE_RANGO_SEMANA.exec(rows.join(" "));
    if (!rango) return null;
    var cm = /(\d+)\s*h\s*(\d+)\s*m\b[ \t]*(\d+)?/.exec(rows.join("\n"));
    var conectado = cm ? parseInt(cm[1], 10) * 60 + parseInt(cm[2], 10) : 0;
    var arriba = [];
    for (var i = 0; i < rows.length && rows[i].indexOf("estad") < 0 && rows[i].indexOf("conectado") < 0; i++) {
      var n = dinero(rows[i]);
      if (n !== null) arriba.push(n);
    }
    var pasaElTope = arriba.length >= 2 && arriba[0] > arriba[1] * 1.001 && !diaElegido(lineas, hoy);
    if (conectado <= 1440 && !pasaElTope) return null;
    var total = despues(rows, "ganancias totales");
    if (total === null) total = arriba.length ? arriba[0] : null;
    var inicio = fecha(parseInt(rango[1], 10), MESES.indexOf(rango[2].replace("set", "sep")) + 1, hoy);
    if (total === null || !inicio || conectado > 10080) return null;
    var neta = despues(rows, "tarifa neta");
    var inc = despues(rows, "incentivos");
    return {
      semana: texto(sumarDias(inicio, -((inicio.getUTCDay() + 6) % 7))),
      total: total,
      neta: neta === null ? total : neta,
      incentivos: inc === null ? 0 : inc,
      conectado_min: conectado,
      viajes: cm && cm[3] ? parseInt(cm[3], 10) : 0
    };
  }

  // Tipo de viaje como lo escribe Uber ("Essential · 6 min 14 seg · 3.29 km"). Vacío si no se reconoce.
  var TIPOS = [[/priori(dad|ty)/, "Prioridad"], [/uber ?xl\b/, "UberXL"], [/uber ?x\b/, "Uber X"], [/essential/, "Essential"], [/com(f|t)ort/, "Comfort"],
               [/black/, "Black"], [/flash/, "Flash"], [/\bmoto\b/, "Moto"], [/\btaxi\b/, "Taxi"]];
  function tipoDeViaje(antes) {
    for (var i = 0; i < TIPOS.length; i++) if (TIPOS[i][0].test(antes)) return TIPOS[i][1];
    return "";
  }

  // ---------- lista de pagos de combustible (de la app del banco o billetera) ----------
  // Renglones como "25/12 — Est Servicio Alaminos: $7.564". Se guarda solo el día y el monto.
  var RE_PAGO_DIA = /^\W{0,3}(?:[oe]\s+)?([\dl]{1,2})\s*\/\s*([\dl]{1,2})(?![\d\/])/;
  var RE_PAGO_PLATA = /(?:\$|(?:^|[\s:])s(?=\s?\d))\s*(\d[\d.,]*)/g;
  function plataPago(s) {
    s = s.replace(/[.,]+$/, "");
    var dec = /[.,](\d{2})$/.exec(s);
    var entero = soloDigitos(dec ? s.slice(0, -3) : s);
    return entero ? Number(entero + (dec ? "." + dec[1] : "")) : 0;
  }
  function leerCargas(lineas, hoy) {
    hoy = hoy || diaDeUber();
    var rows = filas(lineas), cargas = [], cantidad = null, total = null, sinMonto = 0;
    var junto = rows.join(" ");
    var mc = /(\d{1,4})\s*pagos?\s*por\s*(?:\$|s)\s*(\d[\d.,]*\d)/.exec(junto);
    if (mc) { cantidad = Number(mc[1]); total = plataPago(mc[2]); }
    for (var i = 0; i < rows.length; i++) {
      var m = RE_PAGO_DIA.exec(rows[i]);
      if (!m) continue;
      var f = fecha(parseInt(digitos(m[1]), 10), parseInt(digitos(m[2]), 10), hoy);
      if (!f) continue;
      var resto = rows[i].slice(m[0].length);
      // un nombre largo puede dejar el monto en el renglón de abajo
      if (resto.indexOf("$") < 0 && i + 1 < rows.length && !RE_PAGO_DIA.test(rows[i + 1])) resto += " " + rows[i + 1];
      RE_PAGO_PLATA.lastIndex = 0;
      var plata = null, x;
      while ((x = RE_PAGO_PLATA.exec(resto))) plata = x;
      var ars = plata ? plataPago(plata[1]) : 0;
      if (!(ars > 0)) { if (/[a-z]{3}/.test(resto)) sinMonto++; continue; }
      var lugar = resto.slice(0, plata.index).replace(/^[\s—–\-−_:·•.]+|[\s:—–\-]+$/g, "");
      cargas.push({ dia: texto(f), ars: ars, lugar: lugar });
    }
    return { cargas: cargas, cantidad: cantidad, total: total, sinMonto: sinMonto };
  }

  // ---------- lectura de viajes ----------
  function leer(lineas, hoy) {
    hoy = hoy || diaDeUber();
    var rows = filas(lineas);
    var esResumen = rows.some(function (r) { return r.indexOf("conectado") >= 0 || r.indexOf("ganancias totales") >= 0; });
    if (esResumen) {
      var s = resumenDeSemana(lineas, rows, hoy);
      if (s) return { viajes: [], incentivos: [], resumenes: [], semanas: [s] };
      var r = resumenDelDia(lineas, rows, hoy);
      return { viajes: [], incentivos: [], resumenes: r ? [r] : [], semanas: [] };
    }

    var viajes = [], incentivos = [];
    var dia = null, precio = 0, pendiente = null, dinamico = 0, efectivo = 0;

    function cerrar() {
      if (pendiente === null) return;
      var txt = pendiente; pendiente = null;
      var mh = RE_HORA.exec(txt);
      if (!mh) return;
      var h = parseInt(digitos(mh[1]), 10);
      if (isNaN(h)) return;
      h = h % 12;
      if (mh[3] === "p") h += 12;
      var hora = (h < 10 ? "0" : "") + h + ":" + digitos(mh[2]);
      var resto = txt.slice(0, mh.index) + txt.slice(mh.index + mh[0].length);
      var fdia = dia ? texto(dia) : null;
      if (resto.indexOf("desaf") >= 0) {
        if (resto.indexOf("completados") >= 0 && precio > 0) incentivos.push({ dia: fdia, hora: hora, ars: precio });
        return;
      }
      if (precio === 0 && resto.indexOf("cancel") >= 0) {
        viajes.push({ dia: fdia, hora: hora, ars: 0, segundos: 0, km: 0, dinamico: 0, efectivo: 0, cancelado: true, tipo: "" });
        return;
      }
      var mm = RE_MINUTOS.exec(resto);
      var segundos = mm ? parseInt(digitos(mm[1]), 10) * 60 + parseInt(digitos(mm[2]), 10) : null;
      var mk = RE_KM.exec(resto);
      var km = mk ? distancia(mk[1], segundos || 0) : null;
      if (mm || km !== null || resto.indexOf("essential") >= 0 || resto.indexOf("uber") >= 0) {
        if (precio <= 0) return;
        viajes.push({ dia: fdia, hora: hora, ars: precio, segundos: segundos || 0, km: km || 0, dinamico: dinamico, efectivo: efectivo, cancelado: false,
          tipo: tipoDeViaje(mm ? resto.slice(0, mm.index) : resto.slice(0, 60)) });
      }
    }

    rows.forEach(function (fila) {
      var enc = RE_ENCABEZADO.exec(fila);
      var plata = dinero(fila);
      if (enc) {
        cerrar();
        dia = fecha(parseInt(enc[2], 10), MESES.indexOf(enc[3].replace("set", "sep")) + 1, hoy);
        return;
      }
      if (fila.indexOf("fin de las actividades") >= 0) { cerrar(); return; }
      if (plata !== null && fila.indexOf("din") >= 0 && fila.indexOf("tarifa") >= 0) { dinamico = plata; return; }
      if (plata !== null && fila.indexOf("efectivo") >= 0) { efectivo = plata; return; }
      if (plata === null) { if (pendiente !== null) pendiente += " " + fila; return; }
      cerrar();
      precio = plata; dinamico = 0; efectivo = 0; pendiente = fila;
    });
    cerrar();
    return { viajes: viajes, incentivos: incentivos, resumenes: [], semanas: [] };
  }

  // Texto legible de lo que leyó el lector (sin las líneas con la dirección del viaje, por privacidad)
  function legible(lineas) {
    return filas(lineas).filter(function (r) {
      return r.indexOf(", ar") < 0 && r.indexOf("córdoba") < 0 && r.indexOf("cordoba") < 0;
    }).join("\n");
  }

  // ---------- métricas de un día ----------
  // viajes: los guardados del día; resumen: la fila de uber_dias del día (o null)
  function metricas(viajes, resumen) {
    var reales = viajes.filter(function (v) { return !v.cancelado; });
    var suma = reales.reduce(function (a, v) { return a + Number(v.ars); }, 0);
    var km = reales.reduce(function (a, v) { return a + Number(v.km); }, 0);
    var total = resumen ? Number(resumen.total) : suma;
    var horas = resumen && resumen.conectado_min > 0 ? resumen.conectado_min / 60 : 0;
    return {
      total: total,
      suma: suma,
      cantidad: reales.length,
      cancelados: viajes.length - reales.length,
      promedio: reales.length ? suma / reales.length : 0,
      porHora: horas ? total / horas : null,
      porKm: km > 0 ? suma / km : null,
      km: km,
      incentivos: resumen ? Number(resumen.incentivos) : 0,
      conectadoMin: resumen ? resumen.conectado_min : 0
    };
  }

  var UBER = { leerCargas: leerCargas, leer: leer, legible: legible, metricas: metricas, diaDeUber: diaDeUber, texto: texto, _filas: filas, _importe: importe, _distancia: distancia };
  if (typeof module !== "undefined" && module.exports) module.exports = UBER;
  raiz.UBER = UBER;
})(typeof window !== "undefined" ? window : globalThis);
