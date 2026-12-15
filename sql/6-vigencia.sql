-- ================================================================
-- MONITOREO QR: la ubicación del auto vale más tiempo (20 minutos)
-- Pegá TODO este archivo en Supabase > SQL Editor (en una pestaña vacía,
-- "New query") y tocá "Run".
-- No borra choferes, cuentas ni datos. Se puede correr más de una vez.
--
-- Por qué: Traccar Client frena el GPS cuando el celular está quieto, y
-- Android atrasa sus avisos (cada 10 a 20 minutos). Con 3 minutos de vigencia,
-- un auto parado quedaba en "sin señal". La última posición de un auto quieto
-- sigue siendo la verdadera; apenas se mueve, Traccar vuelve a mandar.
--
-- Es la misma función de 5-panel.sql; lo único que cambia es la vigencia
-- (de 3 a 20 minutos). Si volvés a correr 3-cercania.sql o 5-panel.sql,
-- corré este archivo DESPUÉS.
-- ================================================================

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
  -- y hora de la última consulta (para el aviso "alguien está mirando")
  update public.posiciones
     set ventana_n      = case when now() - ventana_ini > interval '1 minute' then 1 else ventana_n + 1 end,
         ventana_ini    = case when now() - ventana_ini > interval '1 minute' then now() else ventana_ini end,
         pasajero_visto = now()
   where chofer_id = p_id
  returning * into pos;

  if not found then
    return 'sin_senal';               -- el auto nunca mandó ubicación
  end if;
  if pos.ventana_n > 30 then
    return 'sin_senal';               -- demasiadas consultas en este minuto
  end if;
  if now() - pos.actualizada > interval '20 minutes' then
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

revoke all on function public.pasajero_cerca(uuid, double precision, double precision, double precision) from public;
grant execute on function public.pasajero_cerca(uuid, double precision, double precision, double precision) to anon, authenticated;


-- Control: tiene que aparecer 1 fila con la vigencia en 20 minutos
select proname::text as funcion,
       (pg_get_functiondef(oid) like '%interval ''20 minutes''%') as vigencia_20_min
from pg_proc
where pronamespace = 'public'::regnamespace
  and proname = 'pasajero_cerca';
