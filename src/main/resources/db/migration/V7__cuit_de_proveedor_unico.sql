-- Un proveedor se identifica por su CUIT dentro del negocio, también si está inactivo (PP-1).
create unique index proveedores_negocio_cuit_idx on public.proveedores (negocio_id, cuit);
