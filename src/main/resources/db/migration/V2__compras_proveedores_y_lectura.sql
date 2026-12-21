-- Procesamiento OCR, compras y proveedores (07b-esquema-de-datos.md; Diseño 4.3 y 4.6).

-- Cola de lectura: se toma con SELECT ... FOR UPDATE SKIP LOCKED (Diseño 2.3).
create table public.tareas_ocr (
    id             uuid primary key default gen_random_uuid(),
    negocio_id     uuid        not null references public.negocios (id),
    usuario_id     uuid        not null references public.usuarios (id),
    tipo_documento varchar(12) not null check (tipo_documento in ('COMPROBANTE', 'MENU')),
    ruta_archivo   text        not null,
    estado         varchar(12) not null default 'PENDIENTE'
                   check (estado in ('PENDIENTE', 'EN_PROCESO', 'TERMINADA', 'ERROR')),
    intentos       smallint    not null default 0 check (intentos between 0 and 3),
    texto_extraido text,
    resultado      jsonb,
    error          text,
    created_at     timestamptz not null default now(),
    updated_at     timestamptz not null default now()
);
create index tareas_ocr_cola_idx on public.tareas_ocr (estado, created_at);
create index tareas_ocr_negocio_idx on public.tareas_ocr (negocio_id, created_at desc);

-- Un proveedor con comprobantes no se borra: se desactiva (PP-1).
create table public.proveedores (
    id                uuid primary key default gen_random_uuid(),
    negocio_id        uuid         not null references public.negocios (id),
    razon_social      varchar(150) not null,
    cuit              varchar(13)  not null,
    telefono_whatsapp varchar(20),
    email_pedidos     varchar(254),
    rubro             varchar(60),
    observaciones     varchar(300),
    activo            boolean      not null default true
);
create index proveedores_negocio_idx on public.proveedores (negocio_id, razon_social);

create table public.ingredientes (
    id                    uuid primary key default gen_random_uuid(),
    negocio_id            uuid          not null references public.negocios (id),
    nombre                varchar(120)  not null,
    categoria             varchar(20)   not null default 'OTROS'
                          check (categoria in ('CARNES', 'PESCADOS', 'LACTEOS', 'VERDURAS', 'HUEVOS', 'ACEITES',
                                               'DESPENSA', 'BEBIDAS', 'OTROS')),
    unidad_medida         varchar(6)    not null check (unidad_medida in ('KG', 'G', 'L', 'ML', 'UNIDAD')),
    costo_unitario_actual numeric(14,2) not null default 0 check (costo_unitario_actual >= 0),
    stock_actual          numeric(12,3) not null default 0,
    stock_minimo          numeric(12,3) check (stock_minimo >= 0),
    stock_deseado_optimo  numeric(12,3) check (stock_deseado_optimo >= 0),
    unique (negocio_id, nombre)
);
create index ingredientes_negocio_categoria_idx on public.ingredientes (negocio_id, categoria);

create table public.proveedores_ingredientes (
    id             uuid primary key default gen_random_uuid(),
    proveedor_id   uuid    not null references public.proveedores (id),
    ingrediente_id uuid    not null references public.ingredientes (id),
    activo         boolean not null default true,
    unique (proveedor_id, ingrediente_id)
);
create index proveedores_ingredientes_ingrediente_idx on public.proveedores_ingredientes (ingrediente_id);

-- Mientras se lee, los datos pueden faltar; un comprobante confirmado los tiene todos (ID-3).
create table public.comprobantes (
    id                 uuid primary key default gen_random_uuid(),
    negocio_id         uuid          not null references public.negocios (id),
    proveedor_id       uuid          references public.proveedores (id),
    tarea_ocr_id       uuid          references public.tareas_ocr (id),
    pedido_id          uuid,
    tipo               varchar(8)    not null check (tipo in ('FACTURA', 'REMITO')),
    numero_comprobante varchar(30),
    fecha_emision      date,
    monto_total        numeric(14,2) check (monto_total >= 0),
    estado             varchar(12)   not null default 'EN_PROCESO'
                       check (estado in ('EN_PROCESO', 'POR_REVISAR', 'CONFIRMADO', 'CON_ERROR', 'ANULADO')),
    origen             varchar(6)    not null check (origen in ('OCR', 'MANUAL')),
    ruta_archivo       text,
    confirmado_por     uuid          references public.usuarios (id),
    confirmado_at      timestamptz,
    created_at         timestamptz   not null default now(),
    constraint comprobantes_confirmado_completo check (
        estado <> 'CONFIRMADO'
        or (proveedor_id is not null and numero_comprobante is not null
            and fecha_emision is not null and monto_total is not null)
    )
);
create index comprobantes_negocio_idx on public.comprobantes (negocio_id, estado, created_at desc);
-- Rechaza confirmar dos veces el mismo comprobante, aunque se haya subido dos veces (ID-3.1).
create unique index comprobantes_confirmado_unico_idx
    on public.comprobantes (negocio_id, proveedor_id, tipo, numero_comprobante)
    where estado = 'CONFIRMADO';

-- ingrediente_id nulo hasta la revisión; se borran con su comprobante.
create table public.comprobante_items (
    id              uuid primary key default gen_random_uuid(),
    comprobante_id  uuid          not null references public.comprobantes (id) on delete cascade,
    ingrediente_id  uuid          references public.ingredientes (id),
    descripcion     varchar(200)  not null,
    cantidad        numeric(12,3),
    unidad          varchar(6)    check (unidad in ('KG', 'G', 'L', 'ML', 'UNIDAD')),
    precio_unitario numeric(14,2),
    subtotal        numeric(14,2),
    dudoso          boolean       not null default false
);
create index comprobante_items_comprobante_idx on public.comprobante_items (comprobante_id);

-- Solo se agregan filas; anulado = true cuando se anula el comprobante (RNF-12, ID-5).
create table public.historial_precios (
    id              uuid primary key default gen_random_uuid(),
    ingrediente_id  uuid          not null references public.ingredientes (id),
    comprobante_id  uuid          references public.comprobantes (id),
    precio_unitario numeric(14,2) not null check (precio_unitario >= 0),
    fecha_registro  timestamptz   not null default now(),
    origen          varchar(14)   not null check (origen in ('FACTURA', 'AJUSTE_MANUAL')),
    usuario_id      uuid          references public.usuarios (id),
    anulado         boolean       not null default false
);
create index historial_precios_ingrediente_idx on public.historial_precios (ingrediente_id, fecha_registro desc);
