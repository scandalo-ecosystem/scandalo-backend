package ar.com.scandalo.an.dominio;

import java.time.Instant;
import java.util.UUID;

/** Alerta guardada, con el insumo, plato o comprobante que la originó (AN-1). */
public record Alerta(UUID id, TipoAlerta tipo, Severidad severidad, String titulo, String mensaje, UUID entidadId,
		boolean leida, boolean resuelta, Instant fecha) {
}
