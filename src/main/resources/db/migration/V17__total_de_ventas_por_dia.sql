-- Una fila por plato y día, con el total; 0 corrige un plato que no se vendió (IN-5, cambio ventas-del-dia).
alter table public.ventas drop constraint ventas_cantidad_check;
alter table public.ventas add constraint ventas_cantidad_check check (cantidad >= 0);
alter table public.ventas add constraint ventas_una_por_dia unique (negocio_id, plato_id, fecha);
