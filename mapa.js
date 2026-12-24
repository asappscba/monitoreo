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
  return { estilos: estilos, buscar: buscar, poner: poner, filtro: filtro };
})();
