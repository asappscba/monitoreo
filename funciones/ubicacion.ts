// ================================================================
// MONITOREO QR: función "ubicacion" (Supabase Edge Function)
//
// Recibe la ubicación que manda la app Traccar Client desde el celular del auto
// y la guarda llamando a traccar_guardar() (ver sql/4-traccar.sql).
//
// Cómo se instala (una sola vez):
//  1. Supabase > Edge Functions > "Deploy a new function" > "Via Editor".
//  2. Nombre de la función: ubicacion
//  3. Borrá lo que venga de ejemplo, pegá TODO este archivo y tocá "Deploy".
//  4. En la función, buscá "Verify JWT" / "Enforce JWT Verification" y APAGALO.
//     (Traccar no puede mandar contraseñas de Supabase: la llave es el código
//     secreto del chofer, que viaja adentro del pedido.)
//
// Acá NO va ninguna clave secreta. La clave de abajo es la PÚBLICA (la misma de config.js).
// ================================================================

const URL_SUPABASE = Deno.env.get("SUPABASE_URL") || "https://jndkxthwcihmsxdqqhei.supabase.co";
const CLAVE_PUBLICA = "sb_publishable_LX4Ah_sw0NAUe8TwrvZpLg_Xb7a2KhI";
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const EDAD_MAXIMA_MS = 2 * 60 * 1000;   // una posición más vieja que esto se ignora

// Junta todos los datos del pedido en un solo objeto plano, con las claves en minúscula.
// Traccar manda los datos de una de estas formas (según la versión de la app):
//   - en la dirección:  ...?id=CODIGO&lat=-31.4&lon=-64.2&accuracy=10
//   - como formulario:  id=CODIGO&lat=...
//   - como JSON:        {"device_id":"CODIGO","location":{"coords":{"latitude":..,"longitude":..}}}
function aplanar(valor: unknown, salida: Record<string, string>) {
  if (Array.isArray(valor)) { for (const x of valor) aplanar(x, salida); return; }
  if (valor && typeof valor === "object") {
    for (const [k, v] of Object.entries(valor as Record<string, unknown>)) {
      if (v && typeof v === "object") aplanar(v, salida);
      else if (v !== null && v !== undefined) salida[k.toLowerCase()] = String(v);
    }
  }
}

function leerDatos(url: URL, texto: string) {
  const d: Record<string, string> = {};
  for (const [k, v] of url.searchParams) d[k.toLowerCase()] = v;
  if (texto) {
    let json: unknown = null;
    try { json = JSON.parse(texto); } catch (_) { /* no era JSON */ }
    if (json && typeof json === "object") aplanar(json, d);
    else for (const [k, v] of new URLSearchParams(texto)) d[k.toLowerCase()] = v;
  }
  return d;
}

function numero(v: unknown) {
  if (v === undefined || v === null || v === "") return null;
  const n = Number(v);
  return Number.isFinite(n) ? n : null;
}

// La hora puede venir en segundos, milisegundos o como texto (ISO). Si no se entiende, devuelve null.
function marcaDeTiempo(v: unknown) {
  if (v === undefined || v === null || v === "") return null;
  const n = Number(v);
  if (Number.isFinite(n)) return n < 1e12 ? n * 1000 : n;
  const t = Date.parse(String(v));
  return Number.isNaN(t) ? null : t;
}

function responder(estado: number, texto: string) {
  return new Response(texto, { status: estado, headers: { "Content-Type": "text/plain; charset=utf-8" } });
}

export async function atender(req: Request) {
  if (req.method === "OPTIONS") return responder(204, "");
  if (req.method !== "GET" && req.method !== "POST") return responder(405, "metodo no permitido");

  const texto = req.method === "POST" ? await req.text() : "";
  const d = leerDatos(new URL(req.url), texto);

  const codigo = d["device_id"] || d["deviceid"] || d["id"] || "";
  let lat = numero(d["latitude"] ?? d["lat"]);
  let lng = numero(d["longitude"] ?? d["lon"] ?? d["lng"]);
  if ((lat === null || lng === null) && d["location"] && d["location"].includes(",")) {
    const [a, b] = d["location"].split(",");
    lat = numero(a); lng = numero(b);
  }
  const precision = numero(d["accuracy"]) ?? 0;

  // Para revisar en Supabase > Edge Functions > ubicacion > Logs. Solo nombres de datos, nunca valores.
  const claves = Object.keys(d).sort().join(",");

  if (!UUID.test(codigo)) { console.log("rechazado: codigo invalido | datos:", claves); return responder(400, "codigo invalido"); }
  if (lat === null || lng === null) { console.log("rechazado: sin coordenadas | datos:", claves); return responder(400, "sin coordenadas"); }

  // Si Traccar guardó posiciones sin internet y las manda de golpe, las viejas no cuentan
  const hora = marcaDeTiempo(d["timestamp"]);
  if (hora !== null && Date.now() - hora > EDAD_MAXIMA_MS) { console.log("ignorada: posicion vieja"); return responder(200, "ignorada: vieja"); }

  const r = await fetch(URL_SUPABASE + "/rest/v1/rpc/traccar_guardar", {
    method: "POST",
    headers: { "Content-Type": "application/json", apikey: CLAVE_PUBLICA },
    body: JSON.stringify({ p_token: codigo.toLowerCase(), p_lat: lat, p_lng: lng, p_prec: precision })
  });
  let guardada = false;
  try { guardada = r.ok && (await r.json()) === true; } catch (_) { /* respuesta rara */ }
  if (!guardada) { console.log("rechazado: codigo no autorizado o error", r.status); return responder(403, "no autorizado"); }

  console.log("ok | datos:", claves);
  return responder(200, "ok");
}

Deno.serve(atender);
