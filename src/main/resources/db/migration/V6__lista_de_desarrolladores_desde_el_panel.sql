-- La lista de desarrolladores se maneja desde el panel de Supabase, que usa el rol postgres. Las tablas de
-- V5 las creó el rol del backend, así que postgres no las podía ver. El log queda de solo lectura.
-- En las pruebas el rol postgres no existe.
do $$
begin
    if exists (select from pg_roles where rolname = 'postgres') then
        grant select, insert, update, delete on public.desarrolladores_aut to postgres;
        grant select on public.log_desarrolladores to postgres;
    end if;
end $$;
