package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.dominio.Variacion;

/** Lo comprado a un proveedor en un período, por insumo y de mayor a menor monto (RD-3). */
public record ComprasDeProveedor(List<InsumoComprado> insumos) {

	/** Un renglón de una factura confirmada. {@code enPeriodo} es false en la última compra anterior. */
	public record Renglon(UUID proveedorId, UUID comprobanteId, boolean enPeriodo, UUID insumoId, String insumo,
			Unidad unidadInsumo, BigDecimal cantidad, Unidad unidad, BigDecimal precio, BigDecimal subtotal) {
	}

	/** {@code cantidad} en la unidad del insumo; {@code variacion} es null si no hay con qué comparar. */
	public record InsumoComprado(UUID id, String nombre, Unidad unidad, BigDecimal cantidad, BigDecimal monto,
			BigDecimal variacion) {
	}

	/** Los renglones son de un solo proveedor y van por fecha, el más viejo primero. */
	public static ComprasDeProveedor de(List<Renglon> renglones) {
		Map<UUID, List<Renglon>> porInsumo = new LinkedHashMap<>();
		renglones.forEach(r -> porInsumo.computeIfAbsent(r.insumoId(), i -> new ArrayList<>()).add(r));
		return new ComprasDeProveedor(porInsumo.values()
			.stream()
			.filter(rs -> rs.stream().anyMatch(Renglon::enPeriodo))
			.map(ComprasDeProveedor::insumo)
			.sorted(Comparator.comparing(InsumoComprado::monto).reversed().thenComparing(InsumoComprado::nombre))
			.toList());
	}

	private static InsumoComprado insumo(List<Renglon> renglones) {
		Renglon uno = renglones.getFirst();
		// De cada factura queda un precio: dos renglones del mismo insumo son la misma compra.
		Map<UUID, BigDecimal> precios = new LinkedHashMap<>();
		BigDecimal cantidad = BigDecimal.ZERO;
		BigDecimal monto = BigDecimal.ZERO;
		for (Renglon r : renglones) {
			boolean convertible = r.unidad() != null && r.unidad().esCompatible(uno.unidadInsumo());
			if (convertible && r.precio() != null) {
				precios.put(r.comprobanteId(), r.unidad().convertirPrecio(r.precio(), uno.unidadInsumo()));
			}
			if (!r.enPeriodo()) {
				continue;
			}
			if (convertible && r.cantidad() != null) {
				cantidad = cantidad.add(r.unidad().convertir(r.cantidad(), uno.unidadInsumo()));
			}
			if (r.subtotal() != null) {
				monto = monto.add(r.subtotal());
			}
		}
		List<BigDecimal> orden = List.copyOf(precios.values());
		return new InsumoComprado(uno.insumoId(), uno.insumo(), uno.unidadInsumo(), cantidad, monto,
				orden.size() < 2 ? null : Variacion.entre(orden.getFirst(), orden.getLast()));
	}

	/** Promedio de los insumos con variación, todos con el mismo peso; null si no hay ninguno. */
	public BigDecimal variacion() {
		List<BigDecimal> variaciones = insumos.stream()
			.map(InsumoComprado::variacion)
			.filter(Objects::nonNull)
			.toList();
		return variaciones.isEmpty() ? null
				: variaciones.stream()
					.reduce(BigDecimal.ZERO, BigDecimal::add)
					.divide(BigDecimal.valueOf(variaciones.size()), 1, RoundingMode.HALF_UP);
	}

	public BigDecimal montoDeInsumos() {
		return insumos.stream().map(InsumoComprado::monto).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

}
