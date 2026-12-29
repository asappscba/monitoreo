// ================================================================
// Camino a Supabase. Primero se va directo; si la red no llega (por ejemplo, datos de Personal),
// se pasa por el puente del dominio propio (puente.php) durante 5 minutos y después se prueba directo otra vez.
// La dirección de Supabase no cambia, así las sesiones abiertas siguen abiertas.
// ================================================================
(function () {
  const base = (window.CONFIG.SUPABASE_URL || "").replace(/\/+$/, "");
  let puente = "";   // solo desde el dominio propio: desde otro sitio el puente no contesta
  try {
    const u = new URL("puente.php", window.CONFIG.URL_PUBLICA);
    if (u.origin === location.origin) puente = u.href;
  } catch (e) { /* sin dirección pública: siempre directo */ }

  const CLAVE = "rutaPuenteHasta", RATO_MS = 5 * 60 * 1000, ESPERA_MS = 10000;
  let hasta = 0;
  try { hasta = Number(localStorage.getItem(CLAVE)) || 0; } catch (e) { /* sin almacenamiento */ }
  const recordar = (t) => { hasta = t; try { localStorage.setItem(CLAVE, String(t)); } catch (e) { /* idem */ } };

  // Las consultas de solo lectura no esperan para siempre: si no contesta, se prueba el puente
  async function directo(url, init) {
    const metodo = ((init && init.method) || "GET").toUpperCase();
    if ((metodo !== "GET" && metodo !== "HEAD") || (init && init.signal) || !window.AbortController) return fetch(url, init);
    const corte = new AbortController(), reloj = setTimeout(() => corte.abort(), ESPERA_MS);
    try { return await fetch(url, Object.assign({}, init, { signal: corte.signal })); }
    finally { clearTimeout(reloj); }
  }

  async function pedir(entrada, init) {
    const url = typeof entrada === "string" ? entrada : (entrada instanceof URL ? entrada.href : "");
    if (!puente || !url.startsWith(base + "/")) return fetch(entrada, init);
    const porPuente = () => fetch(puente + url.slice(base.length), init);
    if (Date.now() < hasta) {
      try { return await porPuente(); }
      catch (e) { recordar(0); return directo(url, init); }
    }
    try { return await directo(url, init); }
    catch (error) {
      if (init && init.signal && init.signal.aborted) throw error;   // lo canceló la propia página
      let r;
      try { r = await porPuente(); } catch (e) { throw error; }      // no hay internet: el error de siempre
      recordar(Date.now() + RATO_MS);
      return r;
    }
  }

  window.CONEXION = { fetch: pedir };
})();
