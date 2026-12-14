-- ================================================================
-- MONITOREO QR: chequeo de cercanía (el pasajero está cerca del auto)
-- Pegá TODO este archivo en Supabase > SQL Editor y tocá "Run".
-- Va ENCIMA de lo que ya tenés: no borra choferes, cuentas ni datos.
-- Se puede correr más de una vez sin romper nada.
--
-- Cómo funciona:
--  * El panel del chofer manda la ubicación del auto con chofer_enviar_posicion().
--  * La página del pasajero pregunta pasajero_cerca(): la base compara
--    las dos ubicaciones y contesta SOLO 'cerca', 'lejos' o 'sin_senal'.
--  * La ubicación del chofer NO sale nunca de la base. Nadie la puede leer
--    (ni el pasajero, ni otro chofer): la tabla está cerrada con llave.
--  * La ubicación del pasajero NO se guarda: se usa para comparar y listo.
-- ================================================================

-- 1) Última posición conocida de cada auto (una fila por chofer)
create table if not exists public.posiciones (
  chofer_id   uuid primary key references public.choferes (id) on delete cascade,
  lat         double precision not null check (lat between -90 and 90),
  lng         double precision not null check (lng between -180 and 180),
  precision_m real             not null default 0 check (precision_m >= 0),
  actualizada timestamptz      not null default now(),
  -- para limitar las consultas por minuto (ver pasajero_cerca)
  ventana_ini timestamptz      not null default now(),
  ventana_n   integer          not null default 0
);

-- Cerrada con llave: sin permisos y sin políticas = nadie la lee desde afuera.
-- Solo la tocan las funciones de abajo (que corren con permisos de la base).
alter table public.posiciones enable row level security;
revoke all on public.posiciones from anon, authenticated;

-- 2) El chofer manda la posición de SU auto (solo si está activo)
create or replace function public.chofer_enviar_posicion(p_lat double precision, p_lng double precision, p_prec double precision default 0)
returns void
language plpgsql
security definer
set search_path = ''
as $$
declare
  yo uuid := (select auth.uid());
begin
  if yo is null
     or not exists (select 1 from public.choferes where id = yo and estado = 'activo') then
    raise exception 'chofer no autorizado';
  end if;
  if p_lat is null or p_lng is null or p_lat not between -90 and 90 or p_lng not between -180 and 180 then
    raise exception 'posicion no valida';
  end if;

  insert into public.posiciones (chofer_id, lat, lng, precision_m, actualizada)
  values (yo, p_lat, p_lng, least(greatest(coalesce(p_prec, 0), 0), 10000), now())
  on conflict (chofer_id) do update
    set lat = excluded.lat,
        lng = excluded.lng,
        precision_m = excluded.precision_m,
        actualizada = excluded.actualizada;
end;
$$;

-- 3) El chofer borra su posición (cuando apaga el compartir ubicación)
create or replace function public.chofer_borrar_posicion()
returns void
language sql
security definer
set search_path = ''
as $$
  delete from public.posiciones where chofer_id = (select auth.uid());
$$;

-- 4) Lo que pregunta el pasajero: "¿estoy cerca de este auto?"
--    Contesta solo una palabra. Nunca devuelve coordenadas.
--      'cerca'     = está a menos de ~100 m (más un margen por la precisión del GPS)
--      'lejos'     = está más lejos
--      'sin_senal' = el auto no mandó ubicación hace poco, o hubo demasiadas consultas
--    Límite: 30 consultas por minuto por chofer. Sin límite, alguien podría probar
--    muchas posiciones falsas y deducir dónde está el auto.
create or replace function public.pasajero_cerca(p_id uuid, p_lat double precision, p_lng double precision, p_prec double precision default 0)
returns text
language plpgsql
security definer
set search_path = ''
as $$
declare
  pos public.posiciones%rowtype;
  dist double precision;
  margen double precision;
  a double precision;
begin
  if p_id is null or p_lat is null or p_lng is null
     or p_lat not between -90 and 90 or p_lng not between -180 and 180 then
    return 'sin_senal';
  end if;

  -- Solo choferes activos
  if not exists (select 1 from public.choferes where id = p_id and estado = 'activo') then
    return 'sin_senal';
  end if;

  -- Límite de consultas por minuto (se cuenta sobre la fila del chofer)
  update public.posiciones
     set ventana_n   = case when now() - ventana_ini > interval '1 minute' then 1 else ventana_n + 1 end,
         ventana_ini = case when now() - ventana_ini > interval '1 minute' then now() else ventana_ini end
   where chofer_id = p_id
  returning * into pos;

  if not found then
    return 'sin_senal';               -- el auto nunca mandó ubicación
  end if;
  if pos.ventana_n > 30 then
    return 'sin_senal';               -- demasiadas consultas en este minuto
  end if;
  if now() - pos.actualizada > interval '3 minutes' then
    return 'sin_senal';               -- la ubicación del auto está vieja
  end if;

  -- Distancia en metros (fórmula de haversine, sin extensiones)
  a := power(sin(radians(p_lat - pos.lat) / 2), 2)
     + cos(radians(pos.lat)) * cos(radians(p_lat)) * power(sin(radians(p_lng - pos.lng) / 2), 2);
  dist := 2 * 6371000 * asin(least(1, sqrt(a)));

  -- 100 m + un margen por lo imprecisos que son los dos GPS (tope 50 m cada uno)
  margen := 100 + least(greatest(coalesce(p_prec, 0), 0), 50) + least(pos.precision_m, 50);

  return case when dist <= margen then 'cerca' else 'lejos' end;
end;
$$;

-- 5) Quién puede llamar a cada función
revoke all on function public.chofer_enviar_posicion(double precision, double precision, double precision) from public, anon;
revoke all on function public.chofer_borrar_posicion()                                                     from public, anon;
revoke all on function public.pasajero_cerca(uuid, double precision, double precision, double precision)  from public;
grant execute on function public.chofer_enviar_posicion(double precision, double precision, double precision) to authenticated;
grant execute on function public.chofer_borrar_posicion()                                                     to authenticated;
grant execute on function public.pasajero_cerca(uuid, double precision, double precision, double precision)  to anon, authenticated;

-- 6) Control: tienen que aparecer las 3 funciones
select proname as funcion
from pg_proc
where pronamespace = 'public'::regnamespace
  and proname in ('chofer_enviar_posicion', 'chofer_borrar_posicion', 'pasajero_cerca')
order by proname;
