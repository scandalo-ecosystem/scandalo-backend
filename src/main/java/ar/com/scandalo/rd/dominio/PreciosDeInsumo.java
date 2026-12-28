package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Variacion;

/** Los precios de un insumo por fecha: el que regía al empezar el período, si había, y los que siguieron. */
public record PreciosDeInsumo(UUID id, String nombre, List<PrecioRegistrado> precios) {

	/** Cuánto varió desde ese momento, como en la pantalla Insumos (IN-3); null si no tuvo precios nuevos. */
	public BigDecimal variacionDesde(Instant momento) {
		BigDecimal ultimo = precios.getLast().fecha().isBefore(momento) ? null : precios.getLast().precio();
		return Variacion.entre(vigente(momento), ultimo);
	}

	/** El precio anterior a ese momento o, si todavía no tenía, el primero. */
	BigDecimal vigente(Instant momento) {
		return precios.reversed()
			.stream()
			.filter(p -> p.fecha().isBefore(momento))
			.findFirst()
			.orElse(precios.getFirst())
			.precio();
	}

}
