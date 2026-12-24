// ================================================================
// Estilos de mapa (los mismos que usan Ubi Ubi y Trafic/Halcones):
//   Calles    OpenStreetMap, el de siempre
//   Limpio    OpenStreetMap con colores suaves y apagados
//   Satélite  foto de Esri (el modo oscuro no la cambia)
// Cada estilo tiene su ajuste de color para modo claro y para modo oscuro.
// Lo usan chofer.html (el chofer elige en Perfil) e index.html (siempre "Calles").
// ================================================================
window.MAPA = (function () {
  var OSM = "https://tile.openstreetmap.org/{z}/{x}/{y}.png";
  var ESRI = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}";
  var estilos = [
    { id: "calles",   nombre: "Calles",   nota: "El mapa de siempre, con nombres y números de casa.", credito: "© OpenStreetMap",  url: OSM,  muestra: "#f2efe9",
      claro: "none",
      oscuro: "invert(.92) hue-rotate(180deg) saturate(.7)" },
    { id: "limpio",   nombre: "Limpio",   nota: "Colores suaves y apagados, como el rediseño.",       credito: "© OpenStreetMap",  url: OSM,  muestra: "#eceef2",
      claro: "saturate(.25) contrast(.7) brightness(1.1)",
      oscuro: "invert(.92) hue-rotate(180deg) saturate(.3) contrast(.9)" },
    { id: "satelite", nombre: "Satélite", nota: "Foto desde arriba. El modo oscuro no lo cambia.",    credito: "Imagen: Esri, Maxar", url: ESRI, muestra: "#3c5a3b",
      claro: "none", oscuro: "none" }
  ];
  function buscar(id) { for (var i = 0; i < estilos.length; i++) if (estilos[i].id === id) return estilos[i]; return estilos[0]; }

  // Pone (o cambia) el fondo del mapa. `extra` es un texto que se suma al cartelito (por ejemplo la versión).
  function poner(L, mapa, id, oscuro, extra) {
    var e = buscar(id);
    if (mapa._fondo) mapa.removeLayer(mapa._fondo);
    mapa._fondo = L.tileLayer(e.url, { maxZoom: 19, tileSize: 256, attribution: e.credito + (extra ? " · " + extra : "") }).addTo(mapa);
    mapa._fondo.bringToBack();
    filtro(mapa, id, oscuro);
    return e;
  }
  // Solo cambia el ajuste de color (cuando cambia el tema claro/oscuro)
  function filtro(mapa, id, oscuro) {
    var e = buscar(id);
    mapa.getPane("tilePane").style.filter = oscuro ? e.oscuro : e.claro;
  }

  // Opciones para que el mapa de Leaflet se mueva con más fluidez: carga mosaicos mientras se arrastra
  // (no recién al soltar) y guarda más alrededor, así quedan menos huecos en blanco.
  var opciones = { zoomControl: false, updateWhenIdle: false, keepBuffer: 4, inertiaDeceleration: 2500, zoomAnimationThreshold: 6 };

  // Mueve el punto (y el círculo de precisión) suavemente hasta la posición nueva, durante 1 segundo,
  // cuadro por cuadro, igual que Ubi Ubi. Si `seguir`, la cámara va acompañando el movimiento.
  // `marca` guarda el estado de la animación entre una posición y la siguiente.
  var DURACION = 1000, SALTO_GRANDE = 300;   // ms; metros (más que eso se salta de una)
  function mover(mapa, marcador, circulo, destino, precision, seguir, marca) {
    var a = marcador.getLatLng(), b = L.latLng(destino[0], destino[1]);
    if (marca.raf) cancelAnimationFrame(marca.raf);
    circulo.setRadius(precision);
    if (a.distanceTo(b) < 1) { return; }
    var sinAnimar = a.distanceTo(b) > SALTO_GRANDE || (window.matchMedia && matchMedia("(prefers-reduced-motion: reduce)").matches);
    // `seguir` puede ser true/false o una función (para leer el valor actual en cada cuadro)
    var sigue = typeof seguir === "function" ? seguir : function () { return seguir; };
    function poner(p) {
      if (!mapa._loaded) return;            // el mapa se cerró mientras se deslizaba
      marcador.setLatLng(p); circulo.setLatLng(p);
      if (sigue()) mapa.setView(p, mapa.getZoom(), { animate: false });
    }
    if (sinAnimar) { poner(b); return; }
    var t0 = null;
    function paso(ahora) {
      if (t0 === null) t0 = ahora;
      var t = Math.min(1, (ahora - t0) / DURACION);
      poner(L.latLng(a.lat + (b.lat - a.lat) * t, a.lng + (b.lng - a.lng) * t));
      marca.raf = t < 1 ? requestAnimationFrame(paso) : 0;
    }
    marca.raf = requestAnimationFrame(paso);
  }
  return { estilos: estilos, buscar: buscar, poner: poner, filtro: filtro, opciones: opciones, mover: mover };
})();
