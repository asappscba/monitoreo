-- =====================================================================
-- 11-uber-semanas.sql  ·  Resumen de la semana de Uber (para cotejar con los días cargados)
-- Se puede correr más de una vez sin romper nada y NO borra datos.
-- Cada chofer ve y cambia SOLO lo suyo (RLS). El pasajero no ve nada de esto.
-- =====================================================================

create table if not exists public.uber_semanas (
  chofer        uuid        not null references public.choferes(id) on delete cascade,
  semana        date        not null,             -- el lunes de la semana
  total         numeric     not null default 0,   -- ganancias totales
  neta          numeric     not null default 0,   -- tarifa neta
  incentivos    numeric     not null default 0,
  conectado_min integer     not null default 0,
  viajes        integer     not null default 0,
  creado        timestamptz not null default now(),
  primary key (chofer, semana)
);

alter table public.uber_semanas enable row level security;

do $$
begin
  if not exists (select 1 from pg_policies where schemaname = 'public' and tablename = 'uber_semanas' and policyname = 'propio') then
    create policy "propio" on public.uber_semanas for all to authenticated
      using (chofer = auth.uid())
      with check (chofer = auth.uid()
        and exists (select 1 from public.choferes c where c.id = auth.uid() and c.estado = 'activo'));
  end if;
end $$;

revoke all on public.uber_semanas from anon, public;
grant select, insert, update, delete on public.uber_semanas to authenticated;

-- Comprobación: tiene que devolver 1 fila con rls = true
select relname as tabla, relrowsecurity as rls
from pg_class
where relnamespace = 'public'::regnamespace and relname = 'uber_semanas';
