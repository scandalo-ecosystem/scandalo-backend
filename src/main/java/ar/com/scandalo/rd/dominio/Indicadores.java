package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.List;
import java.util.function.Function;

import ar.com.scandalo.in.dominio.Variacion;
import ar.com.scandalo.pc.dominio.Margen;

/**
 * Promedios de los platos analizados y su variación contra los de antes (RD-1). Todos los platos pesan
 * igual. Costo y precio varían en porcentaje, el food cost en puntos y los platos en unidades.
 */
public record Indicadores(Indicador costo, Indicador foodCost, Indicador precio, Indicador platos) {

	/** {@code valor} es null sin platos analizados; {@code variacion}, si antes no había ninguno. */
	public record Indicador(BigDecimal valor, BigDecimal variacion) {
	}

	/** Un plato con costo y precio de carta en un momento. */
	public record PlatoAnalizado(BigDecimal costo, BigDecimal precio) {

		BigDecimal foodCost() {
			return Margen.de(costo, precio, null).foodCost();
		}

	}

	public static Indicadores de(List<PlatoAnalizado> hoy, List<PlatoAnalizado> antes) {
		return new Indicadores(enPorcentaje(hoy, antes, PlatoAnalizado::costo), enPuntos(hoy, antes),
				enPorcentaje(hoy, antes, PlatoAnalizado::precio),
				new Indicador(BigDecimal.valueOf(hoy.size()),
						antes.isEmpty() ? null : BigDecimal.valueOf(hoy.size() - antes.size())));
	}

	private static Indicador enPorcentaje(List<PlatoAnalizado> hoy, List<PlatoAnalizado> antes,
			Function<PlatoAnalizado, BigDecimal> dato) {
		BigDecimal valor = promedio(hoy, dato);
		return new Indicador(redondear(valor, 2), Variacion.entre(promedio(antes, dato), valor));
	}

	private static Indicador enPuntos(List<PlatoAnalizado> hoy, List<PlatoAnalizado> antes) {
		BigDecimal valor = promedio(hoy, PlatoAnalizado::foodCost);
		BigDecimal anterior = promedio(antes, PlatoAnalizado::foodCost);
		return new Indicador(redondear(valor, 1),
				valor == null || anterior == null ? null : redondear(valor.subtract(anterior), 1));
	}

	private static BigDecimal promedio(List<PlatoAnalizado> platos, Function<PlatoAnalizado, BigDecimal> dato) {
		return platos.isEmpty() ? null
				: platos.stream()
					.map(dato)
					.reduce(BigDecimal.ZERO, BigDecimal::add)
					.divide(BigDecimal.valueOf(platos.size()), MathContext.DECIMAL128);
	}

	private static BigDecimal redondear(BigDecimal valor, int decimales) {
		return valor == null ? null : valor.setScale(decimales, RoundingMode.HALF_UP);
	}

}
