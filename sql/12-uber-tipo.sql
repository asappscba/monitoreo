-- Tipo de viaje de Uber (Essential, Uber X, Comfort…). Se puede correr más de una vez; no borra nada.
alter table public.uber_viajes add column if not exists tipo text not null default '';

select column_name, data_type from information_schema.columns
where table_schema = 'public' and table_name = 'uber_viajes' and column_name = 'tipo';
