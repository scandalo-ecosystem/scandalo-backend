package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonProperty;

import ar.com.scandalo.in.dominio.Variacion;

/**
 * El costo y el margen de un plato al comienzo y al final de un período (RD-2). {@code desde} es null si ya tenía
 * costo al empezar; si no, cuándo tuvo el primero. Los márgenes son null si no tenía precio de carta.
 */
public record CambioDePlato(UUID id, String nombre, boolean activo, Instant desde, BigDecimal costoInicial,
		BigDecimal costoFinal, BigDecimal margenInicial, BigDecimal margenFinal) {

	/** Porcentaje con un decimal. */
	@JsonProperty
	public BigDecimal variacionCosto() {
		return Variacion.entre(costoInicial, costoFinal);
	}

	/** Puntos con un decimal. */
	@JsonProperty
	public BigDecimal variacionMargen() {
		return margenInicial == null || margenFinal == null ? null
				: margenFinal.subtract(margenInicial).setScale(1, RoundingMode.HALF_UP);
	}

}
