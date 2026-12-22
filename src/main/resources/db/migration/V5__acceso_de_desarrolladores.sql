-- Acceso a la versión de prueba publicada (cambio acceso-desarrolladores, pedido del usuario del
-- 2026-12-22). Dos tablas técnicas que no están en Diseño: no son parte del producto ni llevan negocio.
-- Los correos se cargan desde el panel de Supabase, nunca en git.

create table public.desarrolladores_aut (
    id         uuid primary key default gen_random_uuid(),
    email      varchar(254) not null unique check (email = lower(btrim(email))),
    nombre     varchar(120),
    activo     boolean      not null default true,
    created_at timestamptz  not null default now()
);

-- sesion_id: sesión de Supabase, para anotar cada ingreso una sola vez.
create table public.log_desarrolladores (
    id         uuid primary key default gen_random_uuid(),
    email      varchar(254) not null,
    evento     varchar(20)  not null check (evento in ('PASO', 'RECHAZADO', 'INGRESO', 'SOLICITUD_RECHAZADA')),
    navegador  varchar(300),
    sesion_id  uuid unique,
    created_at timestamptz  not null default now()
);
create index log_desarrolladores_created_at_idx on public.log_desarrolladores (created_at);

-- V4 activó RLS en las tablas que existían en ese momento.
alter table public.desarrolladores_aut enable row level security;
alter table public.log_desarrolladores enable row level security;
