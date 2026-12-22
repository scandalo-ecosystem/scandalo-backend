-- Revisión y confirmación de comprobantes (CU-10, ID-3).

-- El renglón que no es un insumo (limpieza, por ejemplo) queda para controlar el total, pero no cuenta para los costos.
alter table public.comprobante_items add column excluido boolean not null default false;

-- Un remito casi nunca trae el total: solo se exige en las facturas.
alter table public.comprobantes drop constraint comprobantes_confirmado_completo;
alter table public.comprobantes add constraint comprobantes_confirmado_completo check (
    estado <> 'CONFIRMADO'
    or (proveedor_id is not null and numero_comprobante is not null and fecha_emision is not null
        and (monto_total is not null or tipo = 'REMITO'))
);
