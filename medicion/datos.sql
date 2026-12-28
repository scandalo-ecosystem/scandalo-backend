-- 200 locales inventados con un año de datos (RNF-01, RNF-10). El primero es grande: 200 insumos y
-- 200 platos. Los demás, 80 y 50. Cada uno, 60 comprobantes por mes (supuesto O-06).
set synchronous_commit = off;
create table locales as
  select g as n, gen_random_uuid() as negocio, gen_random_uuid() as usuario,
    case when g = 1 then 200 else 80 end as insumos, case when g = 1 then 200 else 50 end as platos
  from generate_series(1, 200) g;
insert into usuarios (id, email, nombre, consentimiento_at)
  select usuario, usuario || '@ejemplo.com', 'Dueño ' || n, now() from locales;
insert into negocios (id, nombre, tipo_rubro, plan) select negocio, 'Local ' || n, 'RESTAURANTE', 'AVANZADO' from locales;
insert into usuario_negocios (usuario_id, negocio_id, rol) select usuario, negocio, 'DUENO' from locales;

create table prov as select l.n, l.negocio, k, gen_random_uuid() as id from locales l, generate_series(0, 9) k;
insert into proveedores (id, negocio_id, razon_social, cuit)
  select id, negocio, 'Proveedor ' || k, '30-' || (20000000 + k) || '-1' from prov;

create table ins as select l.n, l.negocio, k, gen_random_uuid() as id from locales l, generate_series(0, l.insumos - 1) k;
create index on ins (n, k);
analyze locales, prov, ins;
insert into ingredientes (id, negocio_id, nombre, categoria, unidad_medida, costo_unitario_actual, stock_actual, stock_minimo, stock_deseado_optimo)
  select id, negocio, 'Insumo ' || k, (array['CARNES','LACTEOS','VERDURAS','ALMACEN','OTROS'])[1 + k % 5], 'KG', 1000 + k * 37, 20, 5 + k % 20, 40 from ins;
insert into proveedores_ingredientes (proveedor_id, ingrediente_id)
  select p.id, i.id from ins i join prov p on p.n = i.n and p.k = i.k % 10;

-- Dos comprobantes por día, con ocho ítems del mismo proveedor.
create table comp as
  select l.n, l.negocio, l.usuario, l.insumos, d, v, (d * 2 + v) % 10 as prov, gen_random_uuid() as id
  from locales l, generate_series(0, 364) d, generate_series(0, 1) v;
analyze comp;
insert into comprobantes (id, negocio_id, proveedor_id, tipo, numero_comprobante, fecha_emision, monto_total, estado, origen, confirmado_por, confirmado_at, created_at)
  select c.id, c.negocio, p.id, 'FACTURA', 'A-' || d || '-' || v, current_date - d, 160000, 'CONFIRMADO', 'MANUAL', c.usuario, now() - make_interval(days => d), now() - make_interval(days => d)
  from comp c join prov p on p.n = c.n and p.k = c.prov;
create table it as
  select c.id as comprobante, c.negocio, c.usuario, c.d, i.id as insumo, i.k, 1000 + i.k * 37 + (364 - c.d) as precio
  from comp c, generate_series(0, 7) s, ins i
  where i.n = c.n and i.k = c.prov + 10 * ((c.d + s) % (c.insumos / 10));
analyze it;
insert into comprobante_items (comprobante_id, ingrediente_id, descripcion, cantidad, unidad, precio_unitario, subtotal)
  select comprobante, insumo, 'Insumo ' || k, 10, 'KG', precio, precio * 10 from it;
insert into historial_precios (ingrediente_id, comprobante_id, precio_unitario, fecha_registro, origen, usuario_id)
  select insumo, comprobante, precio, now() - make_interval(days => d), 'FACTURA', usuario from it;
insert into movimientos_stock (negocio_id, ingrediente_id, comprobante_id, tipo_movimiento, cantidad, stock_resultante, usuario_id, fecha)
  select negocio, insumo, comprobante, 'ENTRADA_COMPRA', 10, 20, usuario, now() - make_interval(days => d) from it;

create table pl as select l.n, l.negocio, l.usuario, l.insumos, k, gen_random_uuid() as id from locales l, generate_series(0, l.platos - 1) k;
analyze pl;
insert into platos (id, negocio_id, nombre, categoria, rendimiento_porciones, costo_base_calculado, margen_objetivo_pct, precio_venta_sugerido, precio_carta, precio_carta_at)
  select id, negocio, 'Plato ' || k, (array['ENTRADAS','PRINCIPALES','POSTRES','BEBIDAS'])[1 + k % 4], 1, 3000 + k * 11, 65, 9000 + k * 30, 9500 + k * 17, now() from pl;
insert into plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, costo_calculado_item)
  select p.id, i.id, 0.250, 'KG', 500 from pl p, generate_series(0, 5) s, ins i where i.n = p.n and i.k = (p.k * 7 + s * 13) % p.insumos;
-- Un cambio de costo por semana; en el grande, uno por día.
insert into historial_costos_plato (plato_id, costo_porcion, precio_carta, margen_real_pct, fecha_registro)
  select id, 3000 + (364 - d), 9500, 65, now() - make_interval(days => d) from pl, generate_series(0, 364) d where n = 1 or d % 7 = 0;
insert into ventas (negocio_id, plato_id, fecha, cantidad, usuario_id)
  select negocio, id, current_date - d, 5, usuario from pl, generate_series(0, 89) d;
insert into alertas (negocio_id, tipo_alerta, nivel_severidad, titulo, mensaje, entidad_tipo, entidad_id, resuelta, created_at)
  select negocio, 'AUMENTO_PRECIO', 'WARNING', 'Insumo ' || k || ' aumentó 6%', 'Pasó de $ 1.000 a $ 1.060 por kg.', 'INGREDIENTE', id, s > 0 or k >= 15, now() - make_interval(days => s)
  from ins, generate_series(0, 9) s;
insert into pedidos_proveedor (negocio_id, proveedor_id, estado, canal_envio, total_estimado, fecha_envio, creado_por, created_at)
  select p.negocio, p.id, 'COMPLETADO', 'WHATSAPP', 50000, now() - make_interval(days => d * 7), l.usuario, now() - make_interval(days => d * 7)
  from prov p join locales l on l.n = p.n, generate_series(1, 20) d;
drop table comp; drop table it;
vacuum analyze;
