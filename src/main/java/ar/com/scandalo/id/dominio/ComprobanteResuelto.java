package ar.com.scandalo.id.dominio;

import java.util.UUID;

/**
 * Evento: un comprobante dejó de esperar atención, porque se confirmó o porque se empezó a cargar a mano uno que no
 * se pudo leer. Se publica dentro de la misma transacción (AN-1).
 */
public record ComprobanteResuelto(UUID negocioId, UUID comprobanteId) {
}
