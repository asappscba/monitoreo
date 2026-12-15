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
- `index.html`: página del pasajero. Recibe `?c=<id del chofer>`. Muestra la ubicación del PASAJERO (nunca la del chofer) en un mapa Leaflet + OpenStreetMap a pantalla completa, con el título flotando arriba (transparente como los botones), la cuenta regresiva del tiempo que le queda arriba a la derecha, 4 botones bloqueados con candado flotando abajo (ALERTA, ESCUCHAR, PARAR MOTOR, SOS) y arriba de ellos el aviso chico "Validando ubicación…" (después verificado / no verificado / no disponible). Pide los minutos con la función `minutos_de_chofer`; al vencer muestra "Tu viaje ya terminó". La hora de inicio se guarda en localStorage por chofer (`#reiniciar` al final de la dirección la reinicia). Si el chofer no está activo, muestra "Monitoreo no disponible". Además pregunta con `pasajero_cerca` (cada ~16 segundos, aunque el pasajero esté quieto) si el pasajero está cerca del auto y muestra un aviso chico (verificado / no verificado / no disponible). Si la base contesta `lejos` DOS veces seguidas, el viaje termina: se cierra el mapa y muestra "Tu viaje ya terminó", y queda terminado aunque recargue (`#reiniciar` lo reinicia). La marca de viaje terminado se vence sola 1 hora después de que terminó (por tiempo o por distancia): así el mismo pasajero puede volver a viajar con el mismo QR sin hacer nada. Con `sin_senal` NO corta: el mapa se ve igual.
- `chofer.html`: app del chofer, instalable en el celular (PWA), pensada para celular y también para la compu. Título "TRACKING SYSTEM". Tema claro/oscuro (botón arriba a la derecha, se recuerda en el aparato). Sin sesión: pantalla de entrada con email y clave, "Crear cuenta nueva" (va a `registro.html`) y "Olvidé mi clave / quiero cambiarla" (manda el mail de Supabase; el link vuelve a esta página y pide la clave nueva). Con sesión: mapa a pantalla completa con la ubicación del propio chofer (GPS del celular, Leaflet), 4 botones falsos con candado flotando abajo, una leyenda chica arriba de los botones ("Llegando bien · última ubicación hh:mm:ss" y "Un pasajero está mirando tu ubicación" / "Nadie está mirando"), y arriba la barra con menú (3 rayitas), título y tema. El menú lateral abre pantallas por la dirección (`#perfil`, `#traccar`, `#qr`, `#consola`, así anda el botón "atrás" del celular): **Perfil** (foto o imagen preelegida o selfie, nombre, celular, cambiar clave, instalar app), **Conectar Traccar** (pasos, código secreto, dirección del servidor, copiar, cambiar código, estado), **Mi QR** (QR, imprimir, "Probar como pasajero", validez en minutos 1 a 600) y **Consola de choferes** (solo administrador; en la compu se ve en 3 columnas: pendientes, activos, dados de baja), más "Salir". La tarjeta vieja que mandaba la ubicación desde la propia página se sacó (Chrome le corta el GPS en segundo plano); está en el historial de git si hiciera falta.
- `registro.html`: alta de choferes nuevos (foto de perfil: selfie, foto de la galería o una de 6 imágenes preelegidas; nombre y apellido, celular, email, contraseña y casilla "Autorizar el ingreso con huella o rostro", que por ahora solo se anota y se usa cuando salga el APK). La foto se guarda en `choferes.avatar` (necesita `5-panel.sql`; si falla, se cambia desde Perfil). Quedan en estado `pendiente` hasta que el administrador los autoriza.
- `config.js`: URL del proyecto Supabase y la clave pública (publishable). `MINUTOS_POR_DEFECTO` = 60, se usa si falla la consulta.
- `manifest.webmanifest`, `sw-chofer.js`, `icono-*.png`: lo necesario para instalar el panel como app.
- `funciones/ubicacion.ts`: Edge Function de Supabase (nombre `ubicacion`, con "Verify JWT" APAGADO). Recibe lo que manda la app Traccar Client (acepta datos en la dirección, formulario o JSON), ignora posiciones de más de 2 minutos y llama a `traccar_guardar`. Sin claves secretas (solo la publishable). Se pega a mano en Supabase > Edge Functions > Deploy a new function > Via Editor.
- `sql/`: los scripts para correr en Supabase, en orden (`1-base.sql`, `2-registro.sql`, `3-cercania.sql`, `4-traccar.sql`, `5-panel.sql`, `6-vigencia.sql`). Del 1 al 5 ya están corridos y la función `ubicacion` ya está pegada en Supabase. El 5 también está corrido. El 6 está escrito pero hay que correrlo; mientras no se corra, la ubicación del auto sigue valiendo solo 3 minutos. Si se vuelve a correr el 2 o el 3, correr el 5 y el 6 después (los pisan); si se vuelve a correr el 5, correr el 6 después.

## Base de datos (Supabase)
- Tabla `public.choferes`: id (= auth.users.id), nombre, minutos, celular, estado (`pendiente` | `activo` | `baja`), creado. RLS activado: cada chofer solo ve y cambia su fila.
- Tabla `public.admins`: ids de los administradores. Sin acceso desde afuera.
- Trigger `al_crear_usuario` en auth.users: crea la fila del chofer en estado pendiente.
- Funciones (security definer):
  - `minutos_de_chofer(uuid)`: la única que puede usar el pasajero (anon). Devuelve 0 si el chofer no está activo.
  - `es_admin()`, `admin_lista()`, `admin_cambiar_estado(uuid, text)`: para la consola; chequean adentro que quien llama sea admin.
- Cercanía (`3-cercania.sql`): tabla `public.posiciones` (última posición del auto; cerrada con llave, nadie la lee desde afuera). `chofer_enviar_posicion(lat, lng, precisión)` y `chofer_borrar_posicion()` (solo chofer activo, su propia fila). `pasajero_cerca(uuid, lat, lng, precisión)` (anon): contesta SOLO `cerca` / `lejos` / `sin_senal`, nunca coordenadas. "Cerca" = 100 m más un margen por la precisión del GPS. `sin_senal` si el auto no mandó nada hace más de 20 minutos (era 3; `6-vigencia.sql` lo subió porque Traccar frena el GPS con el celular quieto y Android atrasa sus avisos 10 a 20 minutos; la última posición de un auto parado sigue siendo la verdadera). Tope de 30 consultas por minuto por chofer, para que nadie pueda deducir dónde está el auto probando posiciones falsas. La ubicación del pasajero no se guarda.
- Traccar (`4-traccar.sql`): columna `choferes.token_ubicacion` (código secreto por chofer, distinto del id del QR que es público; el chofer lo lee pero no lo puede editar a mano). `traccar_guardar(token, lat, lng, precisión)` (anon, la usa la Edge Function): solo guarda si el código es de un chofer activo. `chofer_ultima_posicion()` (devuelve solo la hora) y `chofer_nuevo_token()` (cambia el código) para el panel.
- Panel (`5-panel.sql`): `choferes.avatar` (foto chica en base64, máximo 40000 caracteres, o `preset:nombre`; el chofer la cambia). `posiciones.pasajero_visto`: la HORA de la última consulta de un pasajero (`pasajero_cerca` la anota; nunca guarda dónde estaba el pasajero). `chofer_mi_estado()` (chofer): devuelve solo dos horas (última ubicación y última vez que miró un pasajero), nunca coordenadas.
- En Authentication: registro de usuarios nuevos PRENDIDO y "Confirm email" APAGADO (el mail gratis de Supabase no llega bien).

## Reglas que no se rompen
- En el código va SOLO la clave pública (publishable). Nunca la secret / service_role, ni la contraseña de la base de datos. Si Cristian pega una de esas en el chat, avisale que la cambie.
- El pasajero nunca ve la ubicación del chofer, ni su nombre, celular o email. La posición del auto vive solo en la base y solo sale como `cerca`/`lejos`.
- La seguridad está en la base de datos (RLS y funciones), no en esconder botones en la página.
- Un cambio en la base de datos va como un archivo nuevo en `sql/` (por ejemplo `3-patente.sql`), que se pueda correr más de una vez sin romper nada y que no borre datos. Cristian lo copia y lo pega en Supabase > **SQL Editor** > **Run**. Explicale cuándo hacerlo.

## Ideas pendientes
- Campo patente del auto en el registro (sin decidir).
- Cercanía: ya corta el viaje con dos `lejos` seguidos (probado en la calle). Con Traccar Client la ubicación llega bien con el celular quieto (probado); falta probar con Uber abierto manejando, y Cristian contó que Traccar "se cuelga" (sin detalles todavía). La solución de fondo es una app Android propia (APK, con Capacitor, cargando esta misma web) con GPS en segundo plano y huella/rostro del sistema.
- Rediseño (pedido de Cristian, en partes). Parte 1 HECHA (panel del chofer, ver `chofer.html`). Parte 2 HECHA (mapa del pasajero y registro con foto; falta probarlas en celulares reales). Parte 3: APK de Android (con página de descarga y los avisos de instalación de Android), y ahí huella/rostro de verdad. Desde la web solo se podría hacer un bloqueo "de comodidad" con WebAuthn.
- Entrar con número de celular + clave: no se puede sin SMS verificado (se paga). Por ahora, email + clave. Verificar celular y email queda para más adelante.
- Para "Olvidé mi clave": en Supabase > Authentication > URL Configuration, "Site URL" tiene que ser https://asappscba.github.io/monitoreo/ (si no, el link del mail apunta a localhost). El mail gratis de Supabase a veces no llega.
- Se descartó el botón "Iniciar viaje": Cristian no quiere apretar botones mientras trabaja.
- El plan gratis de Supabase se pausa si no se usa una semana.
