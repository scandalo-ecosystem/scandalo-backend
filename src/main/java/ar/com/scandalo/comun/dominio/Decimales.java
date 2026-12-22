package ar.com.scandalo.comun.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

/** Lleva un número a la precisión de su columna: montos (14,2) y cantidades (12,3) (RNF-11). */
public final class Decimales {

	/** Más decimales que estos no son un dato escrito por una persona. */
	private static final int ESCALA_MAXIMA = 30;

	private Decimales() {
	}

	/** Monto con 2 decimales (HALF_UP), o vacío si no entra en numeric(14,2). */
	public static Optional<BigDecimal> monto(BigDecimal valor) {
		return ajustar(valor, 12, 2);
	}

	/** Cantidad con 3 decimales (HALF_UP), o vacío si no entra en numeric(12,3). */
	public static Optional<BigDecimal> cantidad(BigDecimal valor) {
		return ajustar(valor, 9, 3);
	}

	/** El tamaño se mira antes de redondear: 1e999999999 agotaría la memoria al expandirse. */
	private static Optional<BigDecimal> ajustar(BigDecimal valor, int enteros, int decimales) {
		if (valor.scale() > ESCALA_MAXIMA || (long) valor.precision() - valor.scale() > enteros) {
			return Optional.empty();
		}
		return Optional.of(valor.setScale(decimales, RoundingMode.HALF_UP))
			.filter(v -> v.precision() - v.scale() <= enteros);
	}

}
