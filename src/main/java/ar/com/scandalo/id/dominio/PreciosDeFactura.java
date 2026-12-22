package ar.com.scandalo.id.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Unidad;

/** Costo que una factura le da a cada insumo, en la unidad del insumo (ID-3, IN-2, IN-7). */
public final class PreciosDeFactura {

	private record Compra(BigDecimal cantidad, BigDecimal importe) {

		Compra mas(Compra otra) {
			return new Compra(cantidad.add(otra.cantidad), importe.add(otra.importe));
		}

	}

	private PreciosDeFactura() {
	}

	/**
	 * Importe dividido cantidad, con 2 decimales. Si un insumo está en varios renglones, es el promedio según
	 * la cantidad. Los renglones ya vienen completos y con unidades que se pueden convertir.
	 * @return los precios en el orden en que hay que bloquear los insumos
	 */
	public static Map<UUID, BigDecimal> calcular(List<ItemRevisado> items, Map<UUID, Unidad> unidades) {
		Map<UUID, Compra> compras = new TreeMap<>();
		for (ItemRevisado i : items) {
			BigDecimal cantidad = i.unidad().convertir(i.cantidad(), unidades.get(i.ingredienteId()));
			compras.merge(i.ingredienteId(), new Compra(cantidad, i.subtotal()), Compra::mas);
		}
		Map<UUID, BigDecimal> precios = new TreeMap<>();
		compras.forEach((id, c) -> precios.put(id, c.importe().divide(c.cantidad(), 2, RoundingMode.HALF_UP)));
		return precios;
	}

}
