-- Lo mínimo para que el servicio OCR lea la cola y guarde lo leído (CU-09, ID-2).
-- El rol se crea aparte, con su contraseña (docs/rol-ocr.sql); donde no existe, no hace nada.
do $$
begin
    if exists (select from pg_roles where rolname = 'scandalo_ocr') then
        grant usage on schema public to scandalo_ocr;
        grant select, update on public.tareas_ocr, public.comprobantes to scandalo_ocr;
        grant select, insert, delete on public.comprobante_items to scandalo_ocr;
        grant select on public.proveedores to scandalo_ocr;
    end if;
end
$$;
