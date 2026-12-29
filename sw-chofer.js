// ================================================================
// Service worker del panel del chofer (lo que hace que se instale
// como app). Solo atiende chofer.html: la página del pasajero no
// pasa por acá. Si cambiás algo y no lo ves en el celular, subí
// el número de VERSION y volvé a subir este archivo.
// ================================================================
const VERSION = "chofer-v60";
const BASICOS = [
  "chofer.html",
  "config.js", "conexion.js",
  "mapa.js",
  "uber.js", "recorridos.js",
  "manifest.webmanifest",
  "icono-192.png",
  "icono-512.png",
  "icono-maskable-512.png"
];
const LIBRERIAS = ["cdnjs.cloudflare.com", "cdn.jsdelivr.net"];

self.addEventListener("install", (e) => {
  e.waitUntil(caches.open(VERSION).then((c) => c.addAll(BASICOS)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (e) => {
  e.waitUntil(
    caches.keys()
      .then((claves) => Promise.all(claves.filter((k) => k !== VERSION).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener("fetch", (e) => {
  const pedido = e.request;
  if (pedido.method !== "GET") return;
  const url = new URL(pedido.url);
  if (url.pathname.includes("/puente.php")) return;   // va a Supabase: pasa directo y nunca se guarda

  // Las librerías de afuera: primero lo guardado (no cambian)
  if (LIBRERIAS.includes(url.hostname)) {
    e.respondWith(
      caches.match(pedido).then((guardado) => guardado || fetch(pedido).then((resp) => {
        if (resp.ok) { const copia = resp.clone(); caches.open(VERSION).then((c) => c.put(pedido, copia)); }
        return resp;
      }))
    );
    return;
  }

  // Nuestros archivos: primero internet (así ves los cambios), si no hay, lo guardado.
  // Lo que va a Supabase (login, minutos) nunca se guarda: pasa directo.
  if (url.origin === self.location.origin) {
    e.respondWith(
      // "no-cache": pregunta siempre a GitHub si cambió (si no, el navegador puede usar una copia de hasta 10 minutos)
      fetch(pedido.url, { cache: "no-cache" }).then((resp) => {
        if (resp.ok) { const copia = resp.clone(); caches.open(VERSION).then((c) => c.put(pedido, copia)); }
        return resp;
      }).catch(() => caches.match(pedido, { ignoreSearch: true }).then((r) => r || Response.error()))
    );
  }
});
