-- Costeo, inventario y pedidos (07b-esquema-de-datos.md; Diseño 4.4 y 4.6).

create table public.platos (
    id                    uuid primary key default gen_random_uuid(),
    negocio_id            uuid          not null references public.negocios (id),
    nombre                varchar(120)  not null,
    categoria             varchar(20)   not null default 'OTROS'
                          check (categoria in ('ENTRADAS', 'PRINCIPALES', 'GUARNICIONES', 'POSTRES', 'BEBIDAS', 'OTROS')),
    activo                boolean       not null default true,
    ruta_foto             text,
    rendimiento_porciones integer       not null check (rendimiento_porciones > 0),
    costo_base_calculado  numeric(14,2) not null default 0,
    margen_objetivo_pct   numeric(5,2)  not null check (margen_objetivo_pct between 0 and 95),
    precio_venta_sugerido numeric(14,2) not null default 0,
    precio_carta          numeric(14,2) check (precio_carta >= 0),
    unique (negocio_id, nombre)
);
create index platos_negocio_categoria_idx on public.platos (negocio_id, categoria);

-- Renglones de la receta: se borran con su plato; el ingrediente usado no se borra (IN-1).
create table public.plato_items (
    id                   uuid primary key default gen_random_uuid(),
    plato_id             uuid          not null references public.platos (id) on delete cascade,
    ingrediente_id       uuid          not null references public.ingredientes (id),
    cantidad_bruta       numeric(12,3) not null check (cantidad_bruta > 0),
    unidad               varchar(6)    not null check (unidad in ('KG', 'G', 'L', 'ML', 'UNIDAD')),
    porcentaje_merma     numeric(5,2)  not null default 0 check (porcentaje_merma between 0 and 99),
    costo_calculado_item numeric(14,2) not null default 0
);
create index plato_items_plato_idx on public.plato_items (plato_id);
create index plato_items_ingrediente_idx on public.plato_items (ingrediente_id);

-- Solo se agregan filas (RD-2).
create table public.historial_costos_plato (
    id              uuid primary key default gen_random_uuid(),
    plato_id        uuid          not null references public.platos (id),
    costo_porcion   numeric(14,2) not null,
    precio_carta    numeric(14,2),
    margen_real_pct numeric(5,2),
    fecha_registro  timestamptz   not null default now()
);
create index historial_costos_plato_idx on public.historial_costos_plato (plato_id, fecha_registro desc);

-- canal_envio es nulo mientras el pedido es borrador.
create table public.pedidos_proveedor (
    id              uuid primary key default gen_random_uuid(),
    negocio_id      uuid          not null references public.negocios (id),
    proveedor_id    uuid          not null references public.proveedores (id),
    estado          varchar(10)   not null default 'BORRADOR' check (estado in ('BORRADOR', 'ENVIADO', 'COMPLETADO')),
    canal_envio     varchar(8)    check (canal_envio in ('WHATSAPP', 'EMAIL')),
    total_estimado  numeric(14,2) not null default 0,
    fecha_entrega   date,
    forma_pago      varchar(20)   check (forma_pago in ('EFECTIVO', 'TRANSFERENCIA', 'CUENTA_CORRIENTE', 'OTRA')),
    observaciones   varchar(300),
    fecha_envio     timestamptz,
    fecha_recepcion timestamptz,
    creado_por      uuid          not null references public.usuarios (id),
    created_at      timestamptz   not null default now(),
    constraint pedidos_enviado_con_canal check (estado = 'BORRADOR' or canal_envio is not null)
);
create index pedidos_proveedor_negocio_idx on public.pedidos_proveedor (negocio_id, estado, created_at desc);

create table public.pedido_items (
    id                       uuid primary key default gen_random_uuid(),
    pedido_id                uuid          not null references public.pedidos_proveedor (id) on delete cascade,
    ingrediente_id           uuid          not null references public.ingredientes (id),
    cantidad_solicitada      numeric(12,3) not null check (cantidad_solicitada > 0),
    cantidad_recibida        numeric(12,3) check (cantidad_recibida >= 0),
    precio_unitario_estimado numeric(14,2)
);
create index pedido_items_pedido_idx on public.pedido_items (pedido_id);

alter table public.comprobantes
    add constraint comprobantes_pedido_fk foreign key (pedido_id) references public.pedidos_proveedor (id);

create table public.ventas (
    id         uuid primary key default gen_random_uuid(),
    negocio_id uuid        not null references public.negocios (id),
    plato_id   uuid        not null references public.platos (id),
    fecha      date        not null default current_date,
    cantidad   integer     not null check (cantidad > 0),
    usuario_id uuid        not null references public.usuarios (id),
    created_at timestamptz not null default now()
);
create index ventas_negocio_fecha_idx on public.ventas (negocio_id, fecha);

-- Solo se agregan filas; cada movimiento tiene exactamente un origen (RNF-12).
create table public.movimientos_stock (
    id               uuid primary key default gen_random_uuid(),
    negocio_id       uuid          not null references public.negocios (id),
    ingrediente_id   uuid          not null references public.ingredientes (id),
    comprobante_id   uuid          references public.comprobantes (id),
    venta_id         uuid          references public.ventas (id),
    tipo_movimiento  varchar(16)   not null
                     check (tipo_movimiento in ('ENTRADA_COMPRA', 'SALIDA_VENTA', 'AJUSTE_MERMA', 'AJUSTE_RECUENTO',
                                                'REVERSION_COMPRA')),
    cantidad         numeric(12,3) not null check (cantidad <> 0),
    stock_resultante numeric(12,3) not null,
    motivo           varchar(120),
    usuario_id       uuid          references public.usuarios (id),
    fecha            timestamptz   not null default now(),
    constraint movimientos_un_origen check (num_nonnulls(comprobante_id, venta_id, motivo) = 1)
);
create index movimientos_stock_negocio_idx on public.movimientos_stock (negocio_id, ingrediente_id, fecha desc);
