package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;

import ar.com.scandalo.in.dominio.Unidad;

/**
 * Renglón de la receta (PC-2). El costo sale de la cantidad bruta; la merma solo informa cuánto queda.
 * {@code cantidad} es null mientras se está cargando.
 */
public record ItemReceta(InsumoUsado insumo, BigDecimal cantidad, Unidad unidad, BigDecimal merma) {

	/** Costo con dos decimales, o null si falta la cantidad o el precio. */
	public BigDecimal costo() {
		return Escandallo.redondear(costoExacto());
	}

	/** Lo que queda después de limpiar o cocinar, en la unidad de la receta. */
	public BigDecimal cantidadNeta() {
		return cantidad == null ? null : neta(cantidad, merma);
	}

	static BigDecimal neta(BigDecimal cantidad, BigDecimal merma) {
		return cantidad.multiply(BigDecimal.ONE.subtract(merma.movePointLeft(2))).setScale(3, RoundingMode.HALF_UP);
	}

	BigDecimal costoExacto() {
		return cantidad == null || insumo.precio() == null ? null
				: unidad.convertir(cantidad, insumo.unidad()).multiply(insumo.precio());
	}

}
