-- Una sola invitación pendiente por persona y negocio, también con dos solicitudes a la vez (SG-6).
create unique index invitaciones_pendiente_uq on public.invitaciones (negocio_id, lower(email))
    where estado = 'PENDIENTE';
