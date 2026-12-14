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
- `index.html`: página del pasajero. Recibe `?c=<id del chofer>`. Muestra la ubicación del PASAJERO (nunca la del chofer) en un mapa Leaflet + OpenStreetMap, y 4 botones bloqueados con candado: ALERTA, ESCUCHAR, PARAR MOTOR, SOS. Pide los minutos con la función `minutos_de_chofer`; al vencer muestra "Tu viaje ya terminó". La hora de inicio se guarda en localStorage por chofer (`#reiniciar` al final de la dirección la reinicia). Si el chofer no está activo, muestra "Monitoreo no disponible".
- `chofer.html`: panel del chofer, instalable en el celular (PWA). Login con email y contraseña de Supabase. Configura minutos (1 a 600), nombre y celular; muestra e imprime su QR personal. Si el usuario es administrador, muestra la "Consola de choferes" (pendientes, activos, dados de baja).
- `registro.html`: alta de choferes nuevos (nombre y apellido, celular, email, contraseña). Quedan en estado `pendiente` hasta que el administrador los autoriza.
- `config.js`: URL del proyecto Supabase y la clave pública (publishable). `MINUTOS_POR_DEFECTO` = 60, se usa si falla la consulta.
- `manifest.webmanifest`, `sw-chofer.js`, `icono-*.png`: lo necesario para instalar el panel como app.
- `sql/`: los scripts que ya se corrieron en Supabase, en orden (`1-base.sql`, `2-registro.sql`).

## Base de datos (Supabase)
- Tabla `public.choferes`: id (= auth.users.id), nombre, minutos, celular, estado (`pendiente` | `activo` | `baja`), creado. RLS activado: cada chofer solo ve y cambia su fila.
- Tabla `public.admins`: ids de los administradores. Sin acceso desde afuera.
- Trigger `al_crear_usuario` en auth.users: crea la fila del chofer en estado pendiente.
- Funciones (security definer):
  - `minutos_de_chofer(uuid)`: la única que puede usar el pasajero (anon). Devuelve 0 si el chofer no está activo.
  - `es_admin()`, `admin_lista()`, `admin_cambiar_estado(uuid, text)`: para la consola; chequean adentro que quien llama sea admin.
- En Authentication: registro de usuarios nuevos PRENDIDO y "Confirm email" APAGADO (el mail gratis de Supabase no llega bien).

## Reglas que no se rompen
- En el código va SOLO la clave pública (publishable). Nunca la secret / service_role, ni la contraseña de la base de datos. Si Cristian pega una de esas en el chat, avisale que la cambie.
- El pasajero nunca ve la ubicación del chofer, ni su nombre, celular o email.
- La seguridad está en la base de datos (RLS y funciones), no en esconder botones en la página.
- Un cambio en la base de datos va como un archivo nuevo en `sql/` (por ejemplo `3-patente.sql`), que se pueda correr más de una vez sin romper nada y que no borre datos. Cristian lo copia y lo pega en Supabase > **SQL Editor** > **Run**. Explicale cuándo hacerlo.

## Ideas pendientes
- Campo patente del auto en el registro (sin decidir).
- Paso 2: chequear de verdad que el pasajero esté cerca del auto.
- El plan gratis de Supabase se pausa si no se usa una semana.
