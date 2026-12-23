package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * Lo que deja un plato a su precio de carta (PC-3), en porcentajes con 2 decimales. {@code nivel} es null
 * si todavía no hay margen objetivo con qué compararlo.
 */
public record Margen(BigDecimal real, BigDecimal foodCost, Nivel nivel) {

	/** Los mismos cortes que las alertas de margen (AN-1, CP-09). */
	public enum Nivel {

		EN_RANGO,
		/** Hasta 10 puntos por debajo del objetivo. */
		BAJO, CRITICO

	}

	private static final BigDecimal PUNTOS_CRITICO = BigDecimal.TEN;

	/** null si falta el costo o el precio. El costo va sin redondear. */
	public static Margen de(BigDecimal costoPorPorcion, BigDecimal precio, BigDecimal objetivo) {
		if (costoPorPorcion == null || precio == null || precio.signum() <= 0) {
			return null;
		}
		BigDecimal real = porcentaje(precio.subtract(costoPorPorcion), precio);
		return new Margen(real, porcentaje(costoPorPorcion, precio), objetivo == null ? null : nivel(real, objetivo));
	}

	private static Nivel nivel(BigDecimal real, BigDecimal objetivo) {
		if (real.compareTo(objetivo) >= 0) {
			return Nivel.EN_RANGO;
		}
		return real.compareTo(objetivo.subtract(PUNTOS_CRITICO)) >= 0 ? Nivel.BAJO : Nivel.CRITICO;
	}

	private static BigDecimal porcentaje(BigDecimal parte, BigDecimal total) {
		return parte.movePointRight(2).divide(total, MathContext.DECIMAL128).setScale(2, RoundingMode.HALF_UP);
	}

}
