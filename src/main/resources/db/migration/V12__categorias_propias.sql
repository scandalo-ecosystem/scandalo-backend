-- Categorías propias de cada negocio (cambio mejoras-del-equipo, pedido del usuario del 2026-12-22).
-- Una categoría propia se guarda con el nombre que escribió el negocio y existe mientras un insumo la use.
alter table public.ingredientes drop constraint ingredientes_categoria_check;
alter table public.ingredientes alter column categoria type varchar(40);
alter table public.ingredientes add constraint ingredientes_categoria_check
    check (categoria <> '' and categoria = btrim(categoria));
