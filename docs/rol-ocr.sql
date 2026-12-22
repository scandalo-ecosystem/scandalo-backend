-- Alta del rol del servicio OCR en Supabase (cambio leer-comprobantes; CU-09).
-- Se corre UNA sola vez por proyecto, en el editor SQL de Supabase (rol postgres) y ANTES de publicar el
-- backend con la migración V8, que le da permiso sobre las cuatro tablas que usa y nada más.
-- No lleva ninguna contraseña: el rol nace con una aleatoria que nadie conoce.

do $$
begin
    if not exists (select from pg_roles where rolname = 'scandalo_ocr') then
        execute format('create role scandalo_ocr with login bypassrls password %L',
                       replace(gen_random_uuid()::text || gen_random_uuid()::text, '-', ''));
    end if;
end $$;

-- Comprobación: rolcanlogin y rolbypassrls en true; rolsuper en false.
select rolname, rolcanlogin, rolbypassrls, rolsuper from pg_roles where rolname = 'scandalo_ocr';

-- Contraseña definitiva (la pone el USUARIO, nunca la IA, y nunca se guarda en el repositorio), en una
-- consulta aparte y sin guardarla como snippet:
--   alter role scandalo_ocr with password '<la contraseña de tu gestor>';
-- y la misma en DB_CONTRASENA de scandalo-ocr/.env.secretos.
