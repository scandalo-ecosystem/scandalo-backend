-- Hasta cuándo cubrió el último resumen diario de cada persona, para mandar uno por día (AN-3).
alter table public.usuarios add column resumen_enviado_at timestamptz;
