-- ================================================================
-- MONITOREO QR: panel nuevo del chofer (foto de perfil + "alguien está mirando")
-- Pegá TODO este archivo en Supabase > SQL Editor (en una pestaña vacía,
-- "New query") y tocá "Run".
-- Va ENCIMA de lo que ya tenés: no borra choferes, cuentas ni datos.
-- Se puede correr más de una vez sin romper nada.
--
-- Si alguna vez volvés a correr 2-registro.sql o 3-cercania.sql, corré
-- este archivo DESPUÉS (esos dos pisan cosas que este agrega).
--
-- Qué agrega:
--  * choferes.avatar: la foto o imagen del perfil (una foto chica o "preset:nombre").
--  * posiciones.pasajero_visto: la HORA en que un pasajero consultó por última vez
--    (nunca guarda dónde estaba el pasajero).
--  * chofer_mi_estado(): le dice al chofer, en su panel, cuándo llegó su última
--    ubicación y cuándo la miró un pasajero. Solo horas, nunca coordenadas.
-- ================================================================

-- 1) Foto o imagen del perfil
alter table public.choferes add column if not exists avatar text not null default '';

alter table public.choferes drop constraint if exists choferes_avatar_largo;
alter table public.choferes add  constraint choferes_avatar_largo
  check (char_length(avatar) <= 40000);

-- El chofer puede cambiar SU foto (igual que nombre, celular y minutos)
grant update (avatar) on public.choferes to authenticated;

-- 2) Hora de la última consulta de un pasajero
alter table public.posiciones add column if not exists pasajero_visto timestamptz;

-- 3) La consulta del pasajero, igual que en 3-cercania.sql pero anotando la hora
--    en que alguien está mirando. Sigue contestando SOLO 'cerca' / 'lejos' / 'sin_senal'.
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

revoke all on function public.pasajero_cerca(uuid, double precision, double precision, double precision) from public;
grant execute on function public.pasajero_cerca(uuid, double precision, double precision, double precision) to anon, authenticated;

-- 4) Para el panel del chofer: SOLO horas de su propia fila (nunca coordenadas)
create or replace function public.chofer_mi_estado()
returns table (actualizada timestamptz, visto timestamptz)
language sql
stable
security definer
set search_path = ''
as $$
  select p.actualizada, p.pasajero_visto
  from public.posiciones p
  where p.chofer_id = (select auth.uid());
$$;

revoke all on function public.chofer_mi_estado() from public, anon;
grant execute on function public.chofer_mi_estado() to authenticated;

-- 5) Control: tienen que aparecer 2 columnas y 2 funciones
select 'columna' as tipo, (table_name || '.' || column_name)::text as nombre
from information_schema.columns
where table_schema = 'public'
  and ((table_name = 'choferes' and column_name = 'avatar')
    or (table_name = 'posiciones' and column_name = 'pasajero_visto'))
union all
select 'funcion', proname::text
from pg_proc
where pronamespace = 'public'::regnamespace
  and proname in ('pasajero_cerca', 'chofer_mi_estado')
order by 1, 2;
