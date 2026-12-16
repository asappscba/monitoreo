-- ================================================================
-- MONITOREO QR: aprobación automática e invitaciones de un solo uso
-- Pegá TODO este archivo en Supabase > SQL Editor (en una pestaña vacía,
-- "New query") y tocá "Run".
-- No borra choferes, cuentas ni datos. Se puede correr más de una vez.
--
-- Si volvés a correr 2-registro.sql, corré este archivo DESPUÉS
-- (ese archivo pisa la función que arma la fila del chofer).
--
-- Qué agrega:
--  * Un interruptor "aprobar automáticamente" (lo maneja el administrador
--    desde la Consola de choferes). Prendido: quien se registra queda
--    ACTIVO. Apagado: queda PENDIENTE hasta que lo autorices.
--  * Invitaciones de un solo uso: un link que, al registrarse con él,
--    deja al chofer ACTIVO aunque el interruptor esté apagado. Sirve una
--    sola vez (después se registra como cualquiera).
--  * No aprueba retroactivamente a los que ya estaban pendientes.
-- ================================================================

-- 1) Ajustes (tabla cerrada con llave: nadie la lee desde afuera)
create table if not exists public.ajustes (
  clave text primary key,
  valor text not null
);
alter table public.ajustes enable row level security;
revoke all on public.ajustes from anon, authenticated;
insert into public.ajustes (clave, valor) values ('autoaprobar', 'off')
  on conflict (clave) do nothing;

-- 2) Invitaciones (también cerrada con llave)
create table if not exists public.invitaciones (
  codigo    uuid primary key default gen_random_uuid(),
  creada    timestamptz not null default now(),
  usada     timestamptz,
  usada_por uuid
);
alter table public.invitaciones enable row level security;
revoke all on public.invitaciones from anon, authenticated;

-- 3) Cuando alguien se registra: queda activo si el interruptor está prendido
--    o si vino con una invitación sin usar; si no, queda pendiente.
create or replace function public.crear_chofer()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
declare
  v_estado text := 'pendiente';
  v_cod    uuid;
begin
  if coalesce((select valor from public.ajustes where clave = 'autoaprobar'), 'off') = 'on' then
    v_estado := 'activo';
  end if;

  begin
    v_cod := nullif(new.raw_user_meta_data ->> 'invitacion', '')::uuid;
  exception when others then
    v_cod := null;                      -- código mal escrito: se ignora
  end;
  if v_cod is not null then
    update public.invitaciones
       set usada = now(), usada_por = new.id
     where codigo = v_cod and usada is null;
    if found then v_estado := 'activo'; end if;
  end if;

  insert into public.choferes (id, nombre, celular, estado)
  values (
    new.id,
    left(trim(coalesce(new.raw_user_meta_data ->> 'nombre',  '')), 60),
    left(trim(coalesce(new.raw_user_meta_data ->> 'celular', '')), 25),
    v_estado
  )
  on conflict (id) do nothing;
  return new;
end;
$$;

revoke all on function public.crear_chofer() from public, anon, authenticated;

-- 4) Funciones de la consola (adentro chequean que seas el administrador)
create or replace function public.admin_autoaprobar_leer()
returns boolean
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
  if not public.es_admin() then raise exception 'solo el administrador'; end if;
  return coalesce((select valor from public.ajustes where clave = 'autoaprobar'), 'off') = 'on';
end;
$$;

create or replace function public.admin_autoaprobar_cambiar(p_activo boolean)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not public.es_admin() then raise exception 'solo el administrador'; end if;
  insert into public.ajustes (clave, valor) values ('autoaprobar', case when p_activo then 'on' else 'off' end)
  on conflict (clave) do update set valor = excluded.valor;
end;
$$;

create or replace function public.admin_invitacion_nueva()
returns uuid
language plpgsql
security definer
set search_path = ''
as $$
declare v uuid;
begin
  if not public.es_admin() then raise exception 'solo el administrador'; end if;
  insert into public.invitaciones default values returning codigo into v;
  return v;
end;
$$;

create or replace function public.admin_invitaciones_lista()
returns table (codigo uuid, creada timestamptz)
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
  if not public.es_admin() then raise exception 'solo el administrador'; end if;
  return query
    select i.codigo, i.creada from public.invitaciones i
    where i.usada is null order by i.creada desc limit 50;
end;
$$;

create or replace function public.admin_invitacion_borrar(p_codigo uuid)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not public.es_admin() then raise exception 'solo el administrador'; end if;
  delete from public.invitaciones where codigo = p_codigo and usada is null;
end;
$$;

revoke all on function public.admin_autoaprobar_leer()          from public, anon;
revoke all on function public.admin_autoaprobar_cambiar(boolean) from public, anon;
revoke all on function public.admin_invitacion_nueva()          from public, anon;
revoke all on function public.admin_invitaciones_lista()        from public, anon;
revoke all on function public.admin_invitacion_borrar(uuid)     from public, anon;
grant execute on function public.admin_autoaprobar_leer()          to authenticated;
grant execute on function public.admin_autoaprobar_cambiar(boolean) to authenticated;
grant execute on function public.admin_invitacion_nueva()          to authenticated;
grant execute on function public.admin_invitaciones_lista()        to authenticated;
grant execute on function public.admin_invitacion_borrar(uuid)     to authenticated;

-- 5) Para que la página de registro avise si el link de invitación sirve todavía
--    (solo contesta sí o no; el código es un número larguísimo imposible de adivinar)
create or replace function public.invitacion_valida(p_codigo uuid)
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (select 1 from public.invitaciones where codigo = p_codigo and usada is null);
$$;

revoke all on function public.invitacion_valida(uuid) from public;
grant execute on function public.invitacion_valida(uuid) to anon, authenticated;

-- 6) Control: tienen que aparecer 2 tablas y 6 funciones (8 filas)
select 'tabla' as tipo, tablename::text as nombre
from pg_tables where schemaname = 'public' and tablename in ('ajustes', 'invitaciones')
union all
select 'funcion', proname::text
from pg_proc
where pronamespace = 'public'::regnamespace
  and proname in ('admin_autoaprobar_leer', 'admin_autoaprobar_cambiar', 'admin_invitacion_nueva',
                  'admin_invitaciones_lista', 'admin_invitacion_borrar', 'invitacion_valida')
order by 1, 2;
