-- =====================================================================
-- 8-uber.sql  ·  Métricas de Uber (ganancias por día, viajes e incentivos)
-- Se puede correr más de una vez sin romper nada y NO borra datos.
-- Cada chofer ve y cambia SOLO lo suyo (RLS). El pasajero no ve nada de esto.
-- Pegalo en Supabase > SQL Editor > New query > Run.
-- =====================================================================

-- Resumen de un día (lo que muestra la pantalla "Ganancias" de Uber)
create table if not exists public.uber_dias (
  chofer        uuid        not null references public.choferes(id) on delete cascade,
  dia           date        not null,
  total         numeric     not null default 0,   -- ganancias totales
  neta          numeric     not null default 0,   -- tarifa neta
  incentivos    numeric     not null default 0,
  conectado_min integer     not null default 0,   -- tiempo conectado, en minutos
  viajes        integer     not null default 0,
  creado        timestamptz not null default now(),
  primary key (chofer, dia)
);

-- Un viaje (o un viaje cancelado) leído de la captura del día
create table if not exists public.uber_viajes (
  id        bigint generated always as identity primary key,
  chofer    uuid    not null references public.choferes(id) on delete cascade,
  dia       date    not null,
  hora      text    not null,                     -- "HH:MM", 24 h
  ars       numeric not null default 0,
  segundos  integer not null default 0,
  km        numeric not null default 0,
  dinamico  numeric not null default 0,
  efectivo  numeric not null default 0,
  cancelado boolean not null default false,
  creado    timestamptz not null default now()
);
-- el mismo viaje (mismo día, hora, importe) no se guarda dos veces: así se pueden cargar capturas que se pisan
create unique index if not exists uber_viajes_unico on public.uber_viajes (chofer, dia, hora, ars, cancelado);
create index if not exists uber_viajes_dia on public.uber_viajes (chofer, dia);

-- Incentivos (desafíos completados)
create table if not exists public.uber_incentivos (
  id      bigint generated always as identity primary key,
  chofer  uuid    not null references public.choferes(id) on delete cascade,
  dia     date    not null,
  hora    text    not null,
  ars     numeric not null default 0,
  creado  timestamptz not null default now()
);
create unique index if not exists uber_incentivos_unico on public.uber_incentivos (chofer, dia, hora, ars);

-- Seguridad: cada chofer solo lo suyo; nadie anónimo
alter table public.uber_dias       enable row level security;
alter table public.uber_viajes     enable row level security;
alter table public.uber_incentivos enable row level security;

do $$
declare t text;
begin
  foreach t in array array['uber_dias','uber_viajes','uber_incentivos'] loop
    execute format('drop policy if exists "propio" on public.%I', t);
    execute format($p$create policy "propio" on public.%I for all to authenticated
                      using (chofer = auth.uid())
                      with check (chofer = auth.uid()
                        and exists (select 1 from public.choferes c where c.id = auth.uid() and c.estado = 'activo'))$p$, t);
    execute format('revoke all on public.%I from anon, public', t);
    execute format('grant select, insert, update, delete on public.%I to authenticated', t);
  end loop;
end $$;

-- Comprobación: tiene que devolver 3 filas (las tres tablas con RLS prendido)
select relname as tabla, relrowsecurity as rls
from pg_class
where relnamespace = 'public'::regnamespace
  and relname in ('uber_dias','uber_viajes','uber_incentivos')
order by relname;
