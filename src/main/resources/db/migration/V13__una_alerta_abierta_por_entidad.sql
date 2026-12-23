-- Una sola alerta sin resolver por tipo y entidad (AN-1, cambio generar-alertas).
create unique index alertas_abierta_idx on public.alertas (negocio_id, tipo_alerta, entidad_id) where not resuelta;
