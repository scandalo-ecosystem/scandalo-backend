package ar.com.scandalo.an.dominio;

import java.time.Instant;
import java.util.UUID;

/**
 * Alerta guardada, con el insumo, plato o comprobante que la originó (AN-1). {@code estado} es el del comprobante
 * hoy, para saber a qué pantalla lleva; null en las demás.
 */
public record Alerta(UUID id, TipoAlerta tipo, Severidad severidad, String titulo, String mensaje, UUID entidadId,
		String estado, boolean leida, boolean resuelta, Instant fecha) {
}
