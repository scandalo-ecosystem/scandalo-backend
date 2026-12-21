-- Identidad, acceso y notificaciones (07b-esquema-de-datos.md; Diseño 4.2 y 4.6).

create table public.negocios (
    id                 uuid primary key default gen_random_uuid(),
    nombre             varchar(120) not null,
    tipo_rubro         varchar(20)  not null,
    cuit_rut           varchar(13),
    moneda_defecto     char(3)      not null default 'ARS',
    plan               varchar(10)  not null check (plan in ('BASICO', 'AVANZADO')),
    umbral_aumento_pct numeric(5,2) not null default 5 check (umbral_aumento_pct between 0 and 100),
    resumen_diario     boolean      not null default true,
    alerta_precio      boolean      not null default true,
    alerta_margen      boolean      not null default true,
    alerta_stock       boolean      not null default true,
    created_at         timestamptz  not null default now()
);

-- El id es el que asigna Supabase Auth: no tiene valor por defecto.
create table public.usuarios (
    id                uuid primary key,
    email             varchar(254) not null unique,
    nombre            varchar(120) not null,
    foto_url          text,
    consentimiento_at timestamptz  not null,
    recibe_resumen    boolean      not null default true,
    created_at        timestamptz  not null default now()
);

create table public.usuario_negocios (
    id         uuid primary key default gen_random_uuid(),
    usuario_id uuid        not null references public.usuarios (id),
    negocio_id uuid        not null references public.negocios (id),
    rol        varchar(10) not null check (rol in ('DUENO', 'ENCARGADO', 'COCINERO')),
    created_at timestamptz not null default now(),
    unique (usuario_id, negocio_id)
);
create index usuario_negocios_negocio_idx on public.usuario_negocios (negocio_id);

create table public.invitaciones (
    id           uuid primary key default gen_random_uuid(),
    negocio_id   uuid         not null references public.negocios (id),
    email        varchar(254) not null,
    rol          varchar(10)  not null check (rol in ('DUENO', 'ENCARGADO', 'COCINERO')),
    token        varchar(64)  not null unique,
    estado       varchar(10)  not null default 'PENDIENTE'
                 check (estado in ('PENDIENTE', 'ACEPTADA', 'VENCIDA', 'CANCELADA')),
    vence_at     timestamptz  not null default (now() + interval '7 days'),
    invitado_por uuid         not null references public.usuarios (id),
    created_at   timestamptz  not null default now()
);
create index invitaciones_negocio_idx on public.invitaciones (negocio_id, estado);

-- Tabla técnica del bloqueo por intentos fallidos (SG-3.1, Arquitectura 2.3).
create table public.intentos_ingreso (
    id                uuid primary key default gen_random_uuid(),
    email             varchar(254) not null unique,
    intentos_fallidos smallint     not null default 0 check (intentos_fallidos >= 0),
    bloqueado_hasta   timestamptz,
    ultimo_intento_at timestamptz  not null default now()
);

-- usuario_id nulo = alerta para todos los roles habilitados (AN-5).
create table public.alertas (
    id              uuid primary key default gen_random_uuid(),
    negocio_id      uuid         not null references public.negocios (id),
    usuario_id      uuid         references public.usuarios (id),
    tipo_alerta     varchar(20)  not null
                    check (tipo_alerta in ('AUMENTO_PRECIO', 'MARGEN_EN_RIESGO', 'STOCK_BAJO', 'OCR_PENDIENTE')),
    nivel_severidad varchar(10)  not null check (nivel_severidad in ('INFO', 'WARNING', 'CRITICAL')),
    titulo          varchar(120) not null,
    mensaje         text         not null,
    entidad_tipo    varchar(12)  not null check (entidad_tipo in ('INGREDIENTE', 'PLATO', 'COMPROBANTE')),
    entidad_id      uuid         not null,
    leida           boolean      not null default false,
    resuelta        boolean      not null default false,
    created_at      timestamptz  not null default now()
);
create index alertas_negocio_idx on public.alertas (negocio_id, resuelta, created_at desc);
