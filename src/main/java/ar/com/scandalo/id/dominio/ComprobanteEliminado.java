package ar.com.scandalo.id.dominio;

import java.util.UUID;

/** Evento: se descartó un comprobante, dentro de la misma transacción (AN-1). */
public record ComprobanteEliminado(UUID negocioId, UUID comprobanteId) {
}
