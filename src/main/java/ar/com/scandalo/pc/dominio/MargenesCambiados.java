package ar.com.scandalo.pc.dominio;

import java.util.List;
import java.util.UUID;

/**
 * Evento: pudo cambiar el margen de estos platos por un costo, el precio de carta, el objetivo, la receta o su
 * estado (Observador, AN-1). Va dentro de la transacción que lo cambió, con los platos ya bloqueados.
 */
public record MargenesCambiados(UUID negocioId, List<Plato> platos) {
}
