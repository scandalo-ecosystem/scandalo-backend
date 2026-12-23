package ar.com.scandalo.pc.dominio;

import java.util.UUID;

/** Evento: se eliminó un plato, dentro de la misma transacción (AN-1). */
public record PlatoEliminado(UUID negocioId, UUID platoId) {
}
