-- =====================================================================
-- 10-recorridos.sql  ·  Recorridos del auto (los graba la app de Android)
-- Se puede correr más de una vez sin romper nada y NO borra datos
-- (no usa "drop": Supabase no va a mostrar el aviso amarillo).
-- Cada chofer ve y cambia SOLO lo suyo (RLS). El pasajero no ve nada de esto.
-- Pegalo en Supabase > SQL Editor > New query > Run.
-- =====================================================================

create table if not exists public.uber_recorridos (
  chofer   uuid        not null references public.choferes(id) on delete cascade,
  inicio   timestamptz not null,
  fin      timestamptz not null,
  -- [lat, lng, segundos desde el inicio, metros acumulados, velocidad máxima km/h del tramo]
  puntos   jsonb       not null default '[]'::jsonb
           check (jsonb_typeof(puntos) = 'array' and jsonb_array_length(puntos) <= 30000),
  borrado  boolean     not null default false,
  primary key (chofer, inicio),
  check (fin >= inicio)
);

alter table public.uber_recorridos enable row level security;

do $$
begin
  if not exists (select 1 from pg_policies where schemaname = 'public' and tablename = 'uber_recorridos' and policyname = 'propio') then
    create policy "propio" on public.uber_recorridos for all to authenticated
      using (chofer = auth.uid())
      with check (chofer = auth.uid()
        and exists (select 1 from public.choferes c where c.id = auth.uid() and c.estado = 'activo'));
  end if;
end $$;

revoke all on public.uber_recorridos from anon, public;
grant select, insert, update, delete on public.uber_recorridos to authenticated;

-- Comprobación: tiene que devolver 1 fila con rls = true
select relname as tabla, relrowsecurity as rls
  from pg_class
 where relname = 'uber_recorridos' and relnamespace = 'public'::regnamespace;
