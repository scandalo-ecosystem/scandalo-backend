-- Despierta al backend de Render a la hora del resumen diario (AN-3).
-- Se corre una vez en el SQL Editor de Supabase. No lleva claves: /estado es público.
-- 11:00 y 11:10 UTC son las 08:00 y 08:10 de Argentina; la segunda cubre un arranque lento.
create extension if not exists pg_net;
create extension if not exists pg_cron;

select cron.schedule('despertar-backend', '0,10 11 * * *',
  $$ select net.http_get('https://scandalo-backend.onrender.com/estado', timeout_milliseconds := 60000) $$);

-- Ver las últimas corridas:
--   select status, return_message, start_time from cron.job_run_details order by start_time desc limit 5;
-- Sacarla:
--   select cron.unschedule('despertar-backend');
