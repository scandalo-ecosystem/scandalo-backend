package ar.com.scandalo.in.dominio;

import java.util.Set;
import java.util.UUID;

/**
 * Evento: cambió el costo vigente de estos insumos (Observador, PC-4, AN-1). Se publica una vez por operación,
 * al final y dentro de su transacción, con los insumos ya bloqueados: si quien lo escucha falla, tampoco
 * cambia el costo.
 */
public record CostosCambiados(UUID negocioId, Set<UUID> insumos) {
}
