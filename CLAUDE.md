# Monitoreo QR

App web para choferes de Uber en Córdoba, Argentina. El chofer pega un QR en el auto; el pasajero lo escanea y ve una página que dice que el auto tiene monitoreo, con un mapa. Su objetivo es disuadir robos y dar tranquilidad.

## Quién la mantiene
Cristian, chofer de Uber que está aprendiendo a programar. Habla español rioplatense.
- Explicale en castellano simple, con pasos cortos y numerados, y los botones en **negrita**.
- Antes de un cambio grande, contale en dos líneas qué vas a hacer.
- Después de subir un cambio, decile cómo probarlo desde el celular.

## Dónde vive
- Página publicada con GitHub Pages: https://asappscba.github.io/monitoreo/
- Repositorio: asappscba/monitoreo (todo en la raíz, sin build ni framework, HTML + JS puro).
- Base de datos y usuarios: Supabase, proyecto "monitoreo" (región São Paulo).

## Archivos
- `index.html`: página del pasajero. Recibe `?c=<id del chofer>`. Muestra la ubicación del PASAJERO (nunca la del chofer) en un mapa Leaflet + OpenStreetMap, y 4 botones bloqueados con candado: ALERTA, ESCUCHAR, PARAR MOTOR, SOS. Pide los minutos con la función `minutos_de_chofer`; al vencer muestra "Tu viaje ya terminó". La hora de inicio se guarda en localStorage por chofer (`#reiniciar` al final de la dirección la reinicia). Si el chofer no está activo, muestra "Monitoreo no disponible". Además pregunta con `pasajero_cerca` (cada ~16 segundos, aunque el pasajero esté quieto) si el pasajero está cerca del auto y muestra un aviso chico (verificado / no verificado / no disponible). Si la base contesta `lejos` DOS veces seguidas, el viaje termina: se cierra el mapa y muestra "Tu viaje ya terminó", y queda terminado aunque recargue (`#reiniciar` lo reinicia). La marca de viaje terminado se vence sola 1 hora después de que terminó (por tiempo o por distancia): así el mismo pasajero puede volver a viajar con el mismo QR sin hacer nada. Con `sin_senal` NO corta: el mapa se ve igual.
- `chofer.html`: panel del chofer, instalable en el celular (PWA). Login con email y contraseña de Supabase. Configura minutos (1 a 600), nombre y celular; muestra e imprime su QR personal. Tiene la tarjeta "Ubicación del auto con Traccar" (muestra la dirección del servidor, el código secreto del chofer, botones para copiarlos y cambiarlo, y la hora de la última ubicación recibida) y la tarjeta "Ubicación desde esta página (respaldo)": si la activa, manda la posición del auto cada ~10 segundos (con audio mudo y pantalla encendida para que el celular no la duerma en segundo plano). Al apagarla o salir, borra su posición de la base. Si el usuario es administrador, muestra la "Consola de choferes" (pendientes, activos, dados de baja).
- `registro.html`: alta de choferes nuevos (nombre y apellido, celular, email, contraseña). Quedan en estado `pendiente` hasta que el administrador los autoriza.
- `config.js`: URL del proyecto Supabase y la clave pública (publishable). `MINUTOS_POR_DEFECTO` = 60, se usa si falla la consulta.
- `manifest.webmanifest`, `sw-chofer.js`, `icono-*.png`: lo necesario para instalar el panel como app.
- `funciones/ubicacion.ts`: Edge Function de Supabase (nombre `ubicacion`, con "Verify JWT" APAGADO). Recibe lo que manda la app Traccar Client (acepta datos en la dirección, formulario o JSON), ignora posiciones de más de 2 minutos y llama a `traccar_guardar`. Sin claves secretas (solo la publishable). Se pega a mano en Supabase > Edge Functions > Deploy a new function > Via Editor.
- `sql/`: los scripts para correr en Supabase, en orden (`1-base.sql`, `2-registro.sql`, `3-cercania.sql`, `4-traccar.sql`). Los tres primeros ya están corridos. El 4 está escrito pero hay que correrlo (y pegar la función `ubicacion`) antes de probar Traccar.

## Base de datos (Supabase)
- Tabla `public.choferes`: id (= auth.users.id), nombre, minutos, celular, estado (`pendiente` | `activo` | `baja`), creado. RLS activado: cada chofer solo ve y cambia su fila.
- Tabla `public.admins`: ids de los administradores. Sin acceso desde afuera.
- Trigger `al_crear_usuario` en auth.users: crea la fila del chofer en estado pendiente.
- Funciones (security definer):
  - `minutos_de_chofer(uuid)`: la única que puede usar el pasajero (anon). Devuelve 0 si el chofer no está activo.
  - `es_admin()`, `admin_lista()`, `admin_cambiar_estado(uuid, text)`: para la consola; chequean adentro que quien llama sea admin.
- Cercanía (`3-cercania.sql`): tabla `public.posiciones` (última posición del auto; cerrada con llave, nadie la lee desde afuera). `chofer_enviar_posicion(lat, lng, precisión)` y `chofer_borrar_posicion()` (solo chofer activo, su propia fila). `pasajero_cerca(uuid, lat, lng, precisión)` (anon): contesta SOLO `cerca` / `lejos` / `sin_senal`, nunca coordenadas. "Cerca" = 100 m más un margen por la precisión del GPS. `sin_senal` si el auto no mandó nada hace más de 3 minutos. Tope de 30 consultas por minuto por chofer, para que nadie pueda deducir dónde está el auto probando posiciones falsas. La ubicación del pasajero no se guarda.
- Traccar (`4-traccar.sql`): columna `choferes.token_ubicacion` (código secreto por chofer, distinto del id del QR que es público; el chofer lo lee pero no lo puede editar a mano). `traccar_guardar(token, lat, lng, precisión)` (anon, la usa la Edge Function): solo guarda si el código es de un chofer activo. `chofer_ultima_posicion()` (devuelve solo la hora) y `chofer_nuevo_token()` (cambia el código) para el panel.
- En Authentication: registro de usuarios nuevos PRENDIDO y "Confirm email" APAGADO (el mail gratis de Supabase no llega bien).

## Reglas que no se rompen
- En el código va SOLO la clave pública (publishable). Nunca la secret / service_role, ni la contraseña de la base de datos. Si Cristian pega una de esas en el chat, avisale que la cambie.
- El pasajero nunca ve la ubicación del chofer, ni su nombre, celular o email. La posición del auto vive solo en la base y solo sale como `cerca`/`lejos`.
- La seguridad está en la base de datos (RLS y funciones), no en esconder botones en la página.
- Un cambio en la base de datos va como un archivo nuevo en `sql/` (por ejemplo `3-patente.sql`), que se pueda correr más de una vez sin romper nada y que no borre datos. Cristian lo copia y lo pega en Supabase > **SQL Editor** > **Run**. Explicale cuándo hacerlo.

## Ideas pendientes
- Campo patente del auto en el registro (sin decidir).
- Cercanía: ya corta el viaje con dos `lejos` seguidos (decisión de Cristian, probado en la calle: funciona). El problema era que Chrome en Android le corta el GPS a la página en segundo plano (aunque la batería esté sin restricciones), así que se armó el envío con **Traccar Client** (la app que manda la ubicación; NO Traccar Manager). Falta: correr `sql/4-traccar.sql`, pegar la función `ubicacion`, instalar Traccar Client en el celular del auto y probar con Uber abierto. El formato exacto que manda Traccar Client no está confirmado: la función acepta varios y deja un registro (Edge Functions > ubicacion > Logs) con los NOMBRES de los datos recibidos. Plan B si no anda: app propia para Android con Capacitor.
- Se descartó el botón "Iniciar viaje": Cristian no quiere apretar botones mientras trabaja.
- El plan gratis de Supabase se pausa si no se usa una semana.
