-- =====================================================================
-- 9-combustible.sql  ·  Combustible (GNC / nafta) y km de la jornada
-- Se puede correr más de una vez sin romper nada y NO borra datos
-- (no usa "drop": Supabase no va a mostrar el aviso amarillo).
-- Cada chofer ve y cambia SOLO lo suyo (RLS). El pasajero no ve nada de esto.
-- Pegalo en Supabase > SQL Editor > New query > Run.
-- =====================================================================

-- Una carga de combustible
create table if not exists public.uber_cargas (
  id      bigint generated always as identity primary key,
  chofer  uuid    not null references public.choferes(id) on delete cascade,
  dia     date    not null,
  tipo    text    not null check (tipo in ('GNC', 'Nafta')),
  ars     numeric not null check (ars > 0),
  creado  timestamptz not null default now()
);
create index if not exists uber_cargas_dia on public.uber_cargas (chofer, dia);

-- Km que hizo el auto en el día de Uber (los suma la app de Android con el GPS)
create table if not exists public.uber_km (
  chofer       uuid    not null references public.choferes(id) on delete cascade,
  dia          date    not null,
  km           numeric not null default 0 check (km >= 0),
  actualizado  timestamptz not null default now(),
  primary key (chofer, dia)
);

-- Seguridad: cada chofer solo lo suyo; nadie anónimo
alter table public.uber_cargas enable row level security;
alter table public.uber_km     enable row level security;

do $$
declare t text;
begin
  foreach t in array array['uber_cargas', 'uber_km'] loop
    if not exists (select 1 from pg_policies where schemaname = 'public' and tablename = t and policyname = 'propio') then
      execute format($p$create policy "propio" on public.%I for all to authenticated
                        using (chofer = auth.uid())
                        with check (chofer = auth.uid()
                          and exists (select 1 from public.choferes c where c.id = auth.uid() and c.estado = 'activo'))$p$, t);
    end if;
    execute format('revoke all on public.%I from anon, public', t);
    execute format('grant select, insert, update, delete on public.%I to authenticated', t);
  end loop;
end $$;

-- Comprobación: tiene que devolver 2 filas (las dos tablas con RLS prendido)
select relname as tabla, relrowsecurity as rls
  from pg_class
 where relname in ('uber_cargas', 'uber_km') and relnamespace = 'public'::regnamespace
 order by 1;
