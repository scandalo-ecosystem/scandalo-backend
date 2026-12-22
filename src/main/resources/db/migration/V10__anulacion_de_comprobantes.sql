-- Anulación de comprobantes: quién y cuándo, igual que al confirmar (CU-12, ID-5, RNF-12).
alter table public.comprobantes add column anulado_por uuid references public.usuarios (id);
alter table public.comprobantes add column anulado_at timestamptz;
alter table public.comprobantes add constraint comprobantes_anulacion check (
    estado = 'ANULADO' or (anulado_por is null and anulado_at is null)
);
