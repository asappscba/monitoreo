-- ================================================================
-- MONITOREO QR: ubicación del auto con la app Traccar Client
-- Pegá TODO este archivo en Supabase > SQL Editor (en una pestaña vacía,
-- "New query") y tocá "Run".
-- Va ENCIMA de lo que ya tenés: no borra choferes, cuentas ni datos.
-- Se puede correr más de una vez sin romper nada.
--
-- Cómo funciona:
--  * Cada chofer tiene un CÓDIGO SECRETO (distinto del código del QR, que es público).
--  * La app Traccar Client del celular del auto manda la ubicación con ese código.
--  * Una función de Supabase (funciones/ubicacion.js) recibe el pedido y llama a
--    traccar_guardar(), que revisa el código y guarda la posición.
--  * La posición sigue cerrada con llave: nadie la lee desde afuera, y el pasajero
--    solo recibe "cerca" / "lejos" (ver 3-cercania.sql).
-- ================================================================

-- 1) Código secreto de cada chofer (los que ya existen reciben uno distinto cada uno)
alter table public.choferes add column if not exists token_ubicacion uuid not null default gen_random_uuid();
create unique index if not exists choferes_token_ubicacion_unico on public.choferes (token_ubicacion);
-- El chofer lo puede LEER (su propia fila) pero no cambiar a mano: los permisos de
-- escritura de la tabla siguen siendo solo nombre, celular y minutos (ver 2-registro.sql).

-- 2) Lo que llama la función de Supabase cuando llega una ubicación de Traccar.
--    Si el código no existe o el chofer no está activo, no guarda nada y devuelve false.
create or replace function public.traccar_guardar(p_token uuid, p_lat double precision, p_lng double precision, p_prec double precision default 0)
returns boolean
language plpgsql
security definer
set search_path = ''
as $$
declare
  quien uuid;
begin
  if p_token is null or p_lat is null or p_lng is null
     or p_lat not between -90 and 90 or p_lng not between -180 and 180 then
    return false;
  end if;

  select id into quien from public.choferes where token_ubicacion = p_token and estado = 'activo';
  if quien is null then
    return false;
  end if;

  insert into public.posiciones (chofer_id, lat, lng, precision_m, actualizada)
  values (quien, p_lat, p_lng, least(greatest(coalesce(p_prec, 0), 0), 10000), now())
  on conflict (chofer_id) do update
    set lat = excluded.lat,
        lng = excluded.lng,
        precision_m = excluded.precision_m,
        actualizada = excluded.actualizada;
  return true;
end;
$$;

-- 3) Para el panel: "¿cuándo llegó mi última ubicación?" (solo la hora, nunca el lugar)
create or replace function public.chofer_ultima_posicion()
returns timestamptz
language sql
stable
security definer
set search_path = ''
as $$
  select actualizada from public.posiciones where chofer_id = (select auth.uid());
$$;

-- 4) Para el panel: cambiar el código secreto (si se filtró o lo compartiste sin querer)
create or replace function public.chofer_nuevo_token()
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare
  nuevo uuid := gen_random_uuid();
  filas integer;
begin
  update public.choferes set token_ubicacion = nuevo
  where id = (select auth.uid()) and estado = 'activo';
  get diagnostics filas = row_count;
  if filas = 0 then
    raise exception 'chofer no autorizado';
  end if;
  return nuevo;
end;
$$;

-- 5) Quién puede llamar a cada función
revoke all on function public.traccar_guardar(uuid, double precision, double precision, double precision) from public;
revoke all on function public.chofer_ultima_posicion() from public, anon;
revoke all on function public.chofer_nuevo_token()     from public, anon;
grant execute on function public.traccar_guardar(uuid, double precision, double precision, double precision) to anon, authenticated;
grant execute on function public.chofer_ultima_posicion() to authenticated;
grant execute on function public.chofer_nuevo_token()     to authenticated;

-- 6) Control: tienen que aparecer las 3 funciones y la columna nueva
select 'funcion' as tipo, proname::text as nombre
from pg_proc
where pronamespace = 'public'::regnamespace
  and proname in ('traccar_guardar', 'chofer_ultima_posicion', 'chofer_nuevo_token')
union all
select 'columna', column_name::text
from information_schema.columns
where table_schema = 'public' and table_name = 'choferes' and column_name = 'token_ubicacion'
order by 1, 2;
