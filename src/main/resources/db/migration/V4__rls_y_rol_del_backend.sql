-- RLS activado y sin políticas: la API pública de Supabase no lee ni escribe ninguna tabla
-- (Diseño 4.7, Arquitectura 2.4, CP-12.3). El Backend Core usa su propio rol, que saltea RLS.

do $$
declare
    t text;
begin
    for t in select tablename from pg_tables where schemaname = 'public' loop
        execute format('alter table public.%I enable row level security', t);
    end loop;
end $$;

-- Sin ingreso: el usuario le da LOGIN y contraseña desde el editor SQL (docs/SERVICIOS.md).
do $$
begin
    if not exists (select from pg_roles where rolname = 'scandalo_backend') then
        create role scandalo_backend nologin bypassrls;
    end if;
end $$;

grant usage on schema public to scandalo_backend;
grant select, insert, update, delete on all tables in schema public to scandalo_backend;
alter default privileges in schema public grant select, insert, update, delete on tables to scandalo_backend;
