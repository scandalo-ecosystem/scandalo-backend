-- Alta del rol del Backend Core en Supabase (cambio despliegue-desarrollo; Arquitectura 2.4).
-- Se corre UNA sola vez por proyecto, en el editor SQL de Supabase (rol postgres).
-- No lleva ninguna contraseña: el rol nace con una aleatoria que nadie conoce.
-- Flyway (al arrancar el backend) crea después las 20 tablas con este rol como dueño;
-- la migración V4 encuentra el rol creado y no lo vuelve a crear.

do $$
begin
    if not exists (select from pg_roles where rolname = 'scandalo_backend') then
        execute format('create role scandalo_backend with login bypassrls password %L',
                       replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''));
    end if;
end $$;

-- Flyway crea el esquema flyway (historial) y las tablas en public.
grant connect, create on database postgres to scandalo_backend;
grant usage, create on schema public to scandalo_backend;

-- Comprobación: rolcanlogin, rolbypassrls, crea_esquemas y crea_en_public en true; rolsuper en false.
select r.rolname, r.rolcanlogin, r.rolbypassrls, r.rolsuper,
       has_database_privilege('scandalo_backend', 'postgres', 'CREATE') as crea_esquemas,
       has_schema_privilege('scandalo_backend', 'public', 'CREATE') as crea_en_public
from pg_roles r where r.rolname = 'scandalo_backend';

-- ---------------------------------------------------------------------------------------
-- Contraseña definitiva (la pone el USUARIO, nunca la IA, y nunca se guarda en el repositorio):
-- en el editor SQL, en una consulta aparte y sin guardarla como snippet:
--   alter role scandalo_backend with password '<la contraseña de tu gestor>';
-- y la misma contraseña en la variable DB_CONTRASENA del servicio scandalo-backend en Render.
