-- ================================================================
-- MONITOREO QR: base de datos para varios choferes
-- Pegá TODO este archivo en Supabase > SQL Editor y tocá "Run".
-- Se puede correr más de una vez sin romper nada.
-- ================================================================

-- 1) Tabla con la configuración de cada chofer (una fila por chofer)
create table if not exists public.choferes (
  id      uuid primary key references auth.users (id) on delete cascade,
  nombre  text    not null default '' check (char_length(nombre) <= 60),
  minutos integer not null default 60 check (minutos between 1 and 600)
);

-- 2) Candado: cada chofer solo puede ver y cambiar SU fila
alter table public.choferes enable row level security;

drop policy if exists "chofer ve lo suyo"     on public.choferes;
drop policy if exists "chofer crea lo suyo"   on public.choferes;
drop policy if exists "chofer cambia lo suyo" on public.choferes;

create policy "chofer ve lo suyo" on public.choferes
  for select to authenticated
  using ((select auth.uid()) = id);

create policy "chofer crea lo suyo" on public.choferes
  for insert to authenticated
  with check ((select auth.uid()) = id);

create policy "chofer cambia lo suyo" on public.choferes
  for update to authenticated
  using ((select auth.uid()) = id)
  with check ((select auth.uid()) = id);

-- Los pasajeros (sin cuenta) no pueden leer la tabla para nada
revoke all on public.choferes from anon;
grant select, insert, update on public.choferes to authenticated;

-- 3) Cuando creás un usuario nuevo, se le arma su fila sola (60 minutos)
create or replace function public.crear_chofer()
returns trigger
language plpgsql
security definer
set search_path = ''
as $$
begin
  insert into public.choferes (id) values (new.id)
  on conflict (id) do nothing;
  return new;
end;
$$;

drop trigger if exists al_crear_usuario on auth.users;
create trigger al_crear_usuario
  after insert on auth.users
  for each row execute function public.crear_chofer();

-- Por si ya habías creado algún usuario antes de correr esto
insert into public.choferes (id)
select id from auth.users
on conflict (id) do nothing;

-- 4) Lo único que puede preguntar el pasajero:
--    "¿cuántos minutos tiene este chofer?" (nada más: ni nombre, ni email)
create or replace function public.minutos_de_chofer(p_id uuid)
returns integer
language sql
stable
security definer
set search_path = ''
as $$
  select minutos from public.choferes where id = p_id;
$$;

revoke all on function public.minutos_de_chofer(uuid) from public;
grant execute on function public.minutos_de_chofer(uuid) to anon, authenticated;

-- Esta función es interna: nadie la llama desde afuera
revoke all on function public.crear_chofer() from public, anon, authenticated;
