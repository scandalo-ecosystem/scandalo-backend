package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.dominio.Variacion;

/**
 * El precio de un insumo al comienzo y al final de un período (RD-2). {@code desde} es null si ya tenía precio al
 * empezar; si no, cuándo tuvo el primero.
 */
public record CambioDeInsumo(UUID id, String nombre, Unidad unidad, Instant desde, BigDecimal inicial,
		BigDecimal ultimo) {

	/** Porcentaje con un decimal. */
	@JsonProperty
	public BigDecimal variacion() {
		return Variacion.entre(inicial, ultimo);
	}

}
