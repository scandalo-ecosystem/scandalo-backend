package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Plato de la carta con su receta (PC-1). {@code rutaFoto} y {@code precioCarta} son null si no tiene;
 * {@code precioDesde} es cuándo cambió por última vez el precio (PC-5).
 */
public record Plato(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String rutaFoto,
		Escandallo escandallo, BigDecimal precioCarta, Instant precioDesde) {

	/** null si falta el costo o el precio de carta. */
	public Margen margen() {
		return escandallo.margen(precioCarta);
	}

}
