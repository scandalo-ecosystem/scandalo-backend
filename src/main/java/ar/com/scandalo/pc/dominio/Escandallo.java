package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Costo de una receta y precio que respeta el margen objetivo (PC-3). Las cuentas van sin redondear
 * hasta el resultado. Sin ítems, o si a uno le falta el precio, no hay costo: sumar el resto daría uno
 * más bajo que el real. {@code porciones} y {@code margenObjetivo} son null mientras se están cargando.
 */
public record Escandallo(Integer porciones, BigDecimal margenObjetivo, List<ItemReceta> items) {

	private static final MathContext PRECISION = MathContext.DECIMAL128;

	/** Costo de la receta completa, o null. */
	public BigDecimal costo() {
		return redondear(costoExacto());
	}

	public BigDecimal costoPorPorcion() {
		return redondear(porcionExacta());
	}

	/** Costo por porción ÷ (1 − margen objetivo), o null. */
	public BigDecimal precioSugerido() {
		BigDecimal porcion = porcionExacta();
		return porcion == null || margenObjetivo == null ? null
				: redondear(porcion.divide(BigDecimal.ONE.subtract(margenObjetivo.movePointLeft(2)), PRECISION));
	}

	/** Lo que dejaría a ese precio de carta, o null si falta el costo o el precio. */
	public Margen margen(BigDecimal precioCarta) {
		return Margen.de(porcionExacta(), precioCarta, margenObjetivo);
	}

	/** Porcentaje del costo que se lleva un ítem, con un decimal, o null si no hay costo. */
	public BigDecimal peso(ItemReceta item) {
		BigDecimal total = costoExacto();
		return total == null || total.signum() == 0 ? null
				: item.costoExacto().movePointRight(2).divide(total, 1, RoundingMode.HALF_UP);
	}

	private BigDecimal costoExacto() {
		return items.isEmpty() || items.stream().anyMatch(i -> i.costoExacto() == null) ? null
				: items.stream().map(ItemReceta::costoExacto).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	/**
	 * Cuánto usan esas porciones de cada insumo, en la unidad del insumo: la cantidad bruta, con 3 decimales
	 * recién al final (IN-5, IN-7).
	 */
	public Map<UUID, BigDecimal> consumo(int vendidas) {
		Map<UUID, BigDecimal> total = new LinkedHashMap<>();
		items.forEach(i -> total.merge(i.insumo().id(),
				i.unidad().convertir(i.cantidad(), i.insumo().unidad()).multiply(BigDecimal.valueOf(vendidas)),
				BigDecimal::add));
		total.replaceAll((id, t) -> t.divide(BigDecimal.valueOf(porciones), 3, RoundingMode.HALF_UP));
		return total;
	}

	private BigDecimal porcionExacta() {
		BigDecimal costo = costoExacto();
		return costo == null || porciones == null ? null : costo.divide(BigDecimal.valueOf(porciones), PRECISION);
	}

	static BigDecimal redondear(BigDecimal valor) {
		return valor == null ? null : valor.setScale(2, RoundingMode.HALF_UP);
	}

}
