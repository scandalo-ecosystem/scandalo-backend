-- El servicio OCR avisa cuando termina de leer un comprobante (CU-09, paso 7; AN-1). No puede borrar alertas.
-- Igual que en V8: donde el rol no existe, no hace nada.
do $$
begin
    if exists (select from pg_roles where rolname = 'scandalo_ocr') then
        grant select, insert, update on public.alertas to scandalo_ocr;
    end if;
end
$$;
