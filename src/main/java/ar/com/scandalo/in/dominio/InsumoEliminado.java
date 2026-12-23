package ar.com.scandalo.in.dominio;

import java.util.UUID;

/** Evento: se eliminó un insumo, dentro de la misma transacción (AN-1). */
public record InsumoEliminado(UUID negocioId, UUID insumoId) {
}
