package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Cuánto subieron en promedio los insumos desde el primer día del período (RD-1). Todos pesan igual: el
 * precio de un kilo y el de un litro no se pueden promediar, pero sus variaciones sí.
 */
public final class Evolucion {

	/** Variación promedio, en porcentaje con un decimal, desde ese día y hasta el próximo punto. */
	public record Punto(LocalDate dia, BigDecimal variacion) {
	}

	private Evolucion() {
	}

	/**
	 * El primer día, cada día en que el promedio cambió y el último. Vacío si ningún insumo tiene precio. Cada
	 * insumo se compara con su precio al terminar el primer día; uno que aparece después, con el primero que tuvo,
	 * y hasta entonces cuenta sin cambios, para que sumarlo no baje el promedio.
	 */
	public static List<Punto> de(List<PreciosDeInsumo> insumos, LocalDate desde, LocalDate hasta, ZoneId zona) {
		int dias = (int) (hasta.toEpochDay() - desde.toEpochDay()) + 1;
		BigDecimal[] suma = new BigDecimal[dias];
		Arrays.fill(suma, BigDecimal.ZERO);
		int cuentan = 0;
		for (PreciosDeInsumo insumo : insumos) {
			BigDecimal base = insumo.vigente(desde.plusDays(1).atStartOfDay(zona).toInstant());
			if (base.signum() == 0) {
				continue;
			}
			cuentan++;
			BigDecimal variacion = BigDecimal.ZERO;
			int siguiente = 0;
			for (int d = 0; d < dias; d++) {
				LocalDate dia = desde.plusDays(d);
				while (siguiente < insumo.precios().size()
						&& !insumo.precios().get(siguiente).fecha().atZone(zona).toLocalDate().isAfter(dia)) {
					variacion = insumo.precios()
						.get(siguiente++)
						.precio()
						.subtract(base)
						.movePointRight(2)
						.divide(base, MathContext.DECIMAL128);
				}
				suma[d] = suma[d].add(variacion);
			}
		}
		List<Punto> puntos = new ArrayList<>();
		for (int d = 0; cuentan > 0 && d < dias; d++) {
			BigDecimal promedio = suma[d].divide(BigDecimal.valueOf(cuentan), 1, RoundingMode.HALF_UP);
			if (d == 0 || d == dias - 1 || promedio.compareTo(puntos.getLast().variacion()) != 0) {
				puntos.add(new Punto(desde.plusDays(d), promedio));
			}
		}
		return puntos;
	}

}
