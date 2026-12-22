package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Única definición de la variación de un precio (IN-3): porcentaje con un decimal. */
public final class Variacion {

	/** Decimales con los que se muestra; lo que redondea a cero no es un cambio. */
	private static final int DECIMALES = 1;

	private Variacion() {
	}

	/** Porcentaje entre dos precios, o null si falta alguno: 980 → 1.050 es 7,1. */
	public static BigDecimal entre(BigDecimal anterior, BigDecimal actual) {
		if (anterior == null || actual == null || anterior.signum() == 0) {
			return null;
		}
		return actual.subtract(anterior)
			.movePointRight(2)
			.divide(anterior, DECIMALES, RoundingMode.HALF_UP);
	}

}
