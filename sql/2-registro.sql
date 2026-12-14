-- ================================================================
-- MONITOREO QR: registro de choferes + autorización del administrador
-- Pegá TODO este archivo en Supabase > SQL Editor y tocá "Run".
-- Va ENCIMA de lo que ya tenés: no borra choferes ni cuentas.
-- Se puede correr más de una vez sin romper nada.
-- ================================================================

-- 1) Columnas nuevas en la tabla de choferes
--    Los choferes que ya existen quedan ACTIVOS. Los nuevos, PENDIENTES.
alter table public.choferes add column if not exists celular text not null default '';
alter table public.choferes add column if not exists estado  text not null default 'activo';
alter table public.choferes add column if not exists creado  timestamptz not null default now();
alter table public.choferes alter column estado set default 'pendiente';

alter table public.choferes drop constraint if exists choferes_estado_valido;
alter table public.choferes add  constraint choferes_estado_valido
  check (estado in ('pendiente', 'activo', 'baja'));

alter table public.choferes drop constraint if exists choferes_celular_largo;
alter table public.choferes add  constraint choferes_celular_largo
  check (char_length(celular) <= 25);

-- 2) Quién es el administrador (vos)
create table if not exists public.admins (
  id uuid primary key references auth.users (id) on delete cascade
);
alter table public.admins enable row level security;   -- sin permisos: nadie la lee desde afuera
revoke all on public.admins from anon, authenticated;

insert into public.admins (id)
select id from auth.users where id = 'e5f83431-8df2-404b-a8c2-b8276f20d9ef'
on conflict (id) do nothing;

-- El administrador siempre queda activo
update public.choferes set estado = 'activo'
where id in (select id from public.admins);

-- 3) Candados de la tabla de choferes
--    Cada chofer ve su fila. Solo puede cambiar nombre, celular y minutos,
--    y solo si está activo. El "estado" lo cambia únicamente el administrador.
alter table public.choferes enable row level security;

drop policy if exists "chofer ve lo suyo"     on public.choferes;
drop policy if exists "chofer crea lo suyo"   on public.choferes;
drop policy if exists "chofer cambia lo suyo" on public.choferes;

create policy "chofer ve lo suyo" on public.choferes
  for select to authenticated
  using ((select auth.uid()) = id);

create policy "chofer cambia lo suyo" on public.choferes
  for update to authenticated
  using ((select auth.uid()) = id and estado = 'activo')
  with check ((select auth.uid()) = id and estado = 'activo');

revoke all on public.choferes from anon, authenticated;
grant select on public.choferes to authenticated;
grant update (nombre, celular, minutos) on public.choferes to authenticated;

-- 4) Cuando alguien se registra, se le arma su fila PENDIENTE con su nombre y celular
create or replace function public.crear_chofer()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.choferes (id, nombre, celular, estado)
  values (
    new.id,
    left(trim(coalesce(new.raw_user_meta_data ->> 'nombre',  '')), 60),
    left(trim(coalesce(new.raw_user_meta_data ->> 'celular', '')), 25),
    'pendiente'
  )
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists al_crear_usuario on auth.users;
create trigger al_crear_usuario
  after insert on auth.users
  for each row execute function public.crear_chofer();

revoke all on function public.crear_chofer() from public, anon, authenticated;

-- 5) Lo que pregunta el pasajero: "¿cuántos minutos tiene este chofer?"
--    Si el chofer no está activo (o no existe), contesta 0 y el QR no funciona.
create or replace function public.minutos_de_chofer(p_id uuid)
returns integer
language sql
stable
security definer
set search_path = ''
as $$
  select coalesce(
    (select minutos from public.choferes where id = p_id and estado = 'activo'),
    0);
$$;

revoke all on function public.minutos_de_chofer(uuid) from public;
grant execute on function public.minutos_de_chofer(uuid) to anon, authenticated;

-- 6) Funciones de la consola. Adentro chequean que seas el administrador:
--    aunque alguien las llame, si no es admin no le devuelven nada.
create or replace function public.es_admin()
returns boolean
language sql
stable
security definer
set search_path = ''
as $$
  select exists (select 1 from public.admins where id = (select auth.uid()));
$$;

create or replace function public.admin_lista()
returns table (id uuid, nombre text, celular text, email text, estado text, creado timestamptz)
language plpgsql
stable
security definer
set search_path = ''
as $$
begin
  if not public.es_admin() then
    raise exception 'solo el administrador';
  end if;
  return query
    select c.id, c.nombre, c.celular, u.email::text, c.estado, c.creado
    from public.choferes c
    join auth.users u on u.id = c.id
    order by c.creado desc;
end;
$$;

create or replace function public.admin_cambiar_estado(p_id uuid, p_estado text)
returns void
language plpgsql
security definer
set search_path = ''
as $$
begin
  if not public.es_admin() then
    raise exception 'solo el administrador';
  end if;
  if p_estado not in ('activo', 'baja') then
    raise exception 'estado no valido';
  end if;
  if p_id = (select auth.uid()) then
    raise exception 'no podes darte de baja a vos mismo';
  end if;
  update public.choferes set estado = p_estado where id = p_id;
end;
$$;

revoke all on function public.es_admin()                         from public, anon;
revoke all on function public.admin_lista()                      from public, anon;
revoke all on function public.admin_cambiar_estado(uuid, text)   from public, anon;
grant execute on function public.es_admin()                       to authenticated;
grant execute on function public.admin_lista()                    to authenticated;
grant execute on function public.admin_cambiar_estado(uuid, text) to authenticated;

-- 7) Control: abajo tiene que aparecer TU email. Si sale vacío, avisá.
select u.email as administrador
from public.admins a join auth.users u on u.id = a.id;
