package ar.com.scandalo.an.dominio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import ar.com.scandalo.in.dominio.CostosCambiados.Cambio;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pc.dominio.Margen;
import ar.com.scandalo.pc.dominio.Plato;

/** Alerta por guardar: cuándo corresponde, con qué severidad y con qué texto (AN-1, CP-09). */
public record AlertaNueva(TipoAlerta tipo, Severidad severidad, UUID entidadId, String titulo, String mensaje) {

	private static final int LARGO_TITULO = 120;

	private static final BigDecimal TRIPLE = BigDecimal.valueOf(3);

	private static final Locale ARGENTINA = Locale.of("es", "AR");

	/**
	 * Aumento de un insumo. Vacío si no tenía precio o si subió menos que el umbral, que va en porcentaje.
	 * {@code proveedor} es null en un ajuste manual; {@code platos}, cuántos lo usan.
	 */
	public static Optional<AlertaNueva> porAumento(Cambio c, BigDecimal umbral, String proveedor, int platos) {
		if (c.anterior() == null || c.nuevo() == null || c.nuevo().compareTo(c.anterior()) <= 0) {
			return Optional.empty();
		}
		// Se compara sin dividir, para no redondear: 4,99% no alcanza el 5%.
		BigDecimal subio = c.nuevo().subtract(c.anterior()).movePointRight(2);
		BigDecimal limite = c.anterior().multiply(umbral);
		if (subio.compareTo(limite) < 0) {
			return Optional.empty();
		}
		Severidad severidad = subio.compareTo(limite.multiply(TRIPLE)) >= 0 ? Severidad.CRITICAL : Severidad.WARNING;
		String aumento = " aumentó " + decimales(subio.divide(c.anterior(), MathContext.DECIMAL128), 1) + "%";
		String nuevo = pesos(c.nuevo()) + " por " + nombre(c.unidad());
		String mensaje = proveedor == null ? "Pasó de " + pesos(c.anterior()) + " a " + nuevo + "."
				: proveedor + " lo facturó a " + nuevo + " (antes " + pesos(c.anterior()) + ").";
		if (platos > 0) {
			mensaje += " Afecta el costo de " + platos + (platos == 1 ? " plato." : " platos.");
		}
		return Optional.of(new AlertaNueva(TipoAlerta.AUMENTO_PRECIO, severidad, c.insumoId(),
				titulo(c.nombre(), aumento), mensaje));
	}

	/** Plato debajo de su margen objetivo. Vacío si lo alcanza, está inactivo o no tiene costo o precio. */
	public static Optional<AlertaNueva> porMargen(Plato plato) {
		Margen margen = plato.margen();
		if (!plato.activo() || margen == null || margen.nivel() == null || margen.nivel() == Margen.Nivel.EN_RANGO) {
			return Optional.empty();
		}
		BigDecimal objetivo = plato.escandallo().margenObjetivo();
		BigDecimal puntos = objetivo.subtract(margen.real());
		// Con una diferencia mínima, un solo decimal diría «0,0 puntos».
		int cifras = puntos.compareTo(new BigDecimal("0.1")) < 0 ? 2 : 1;
		return Optional.of(new AlertaNueva(TipoAlerta.MARGEN_EN_RIESGO,
				margen.nivel() == Margen.Nivel.CRITICO ? Severidad.CRITICAL : Severidad.WARNING, plato.id(),
				titulo(plato.nombre(), " quedó con margen de " + decimales(margen.real(), cifras) + "%"),
				"Está %s %s debajo del margen objetivo de %s%%. Revisá el precio de carta o la receta.".formatted(
						decimales(puntos, cifras), puntos.compareTo(BigDecimal.ONE) == 0 ? "punto" : "puntos",
						numero("0.##", objetivo))));
	}

	/** Recorta el nombre si el título no entra en su columna. */
	private static String titulo(String nombre, String resto) {
		int lugar = LARGO_TITULO - resto.length();
		return (nombre.length() > lugar ? nombre.substring(0, lugar - 1).strip() + "…" : nombre) + resto;
	}

	private static String pesos(BigDecimal monto) {
		boolean entero = monto.stripTrailingZeros().scale() <= 0;
		return "$ " + numero(entero ? "#,##0" : "#,##0.00", monto);
	}

	private static String decimales(BigDecimal valor, int cifras) {
		return numero(cifras == 1 ? "#,##0.0" : "#,##0.00", valor);
	}

	private static String numero(String formato, BigDecimal valor) {
		DecimalFormat f = new DecimalFormat(formato, DecimalFormatSymbols.getInstance(ARGENTINA));
		f.setRoundingMode(RoundingMode.HALF_UP);
		return f.format(valor);
	}

	private static String nombre(Unidad unidad) {
		return switch (unidad) {
			case KG -> "kg";
			case G -> "g";
			case L -> "L";
			case ML -> "ml";
			case UNIDAD -> "unidad";
		};
	}

}
