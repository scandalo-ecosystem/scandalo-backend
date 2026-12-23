-- Fecha del último cambio del precio de carta, que muestra el escandallo (CU-23, PC-5).
alter table public.platos add column precio_carta_at timestamptz;
