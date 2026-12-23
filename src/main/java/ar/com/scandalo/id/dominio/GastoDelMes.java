package ar.com.scandalo.id.dominio;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import ar.com.scandalo.comun.dominio.Porcentajes;
import ar.com.scandalo.in.dominio.Categoria;

/**
 * Gasto del mes (CU-12, ID-5). El total es lo que dicen las facturas; se reparte entre las categorías de sus
 * ítems (las seis mayores y el resto en OTROS) y {@code otrosConceptos}: lo facturado que no es de ningún
 * insumo, como el IVA y los ítems que quedaron afuera. Es negativo si las facturas tienen descuentos.
 */
public record GastoDelMes(BigDecimal total, List<Parte> partes, BigDecimal otrosConceptos,
		int porcentajeOtrosConceptos) {

	private static final int A_LA_VISTA = 6;

	public record Parte(String categoria, BigDecimal monto, int porcentaje) {
	}

	public static GastoDelMes de(BigDecimal facturado, Map<String, BigDecimal> porCategoria) {
		List<Entry<String, BigDecimal>> mayores = porCategoria.entrySet()
			.stream()
			.filter(g -> !g.getKey().equals(Categoria.OTROS) && g.getValue().signum() > 0)
			.sorted(Entry.<String, BigDecimal>comparingByValue(Comparator.reverseOrder())
				.thenComparing(Entry.comparingByKey()))
			.limit(A_LA_VISTA)
			.toList();
		BigDecimal items = sumar(porCategoria.values());
		List<Entry<String, BigDecimal>> todas = new ArrayList<>(mayores);
		BigDecimal otros = items.subtract(sumar(mayores.stream().map(Entry::getValue).toList()));
		if (otros.signum() > 0) {
			todas.add(Map.entry(Categoria.OTROS, otros));
		}
		BigDecimal otrosConceptos = facturado.subtract(items);
		// Un descuento no es una porción: en ese caso los porcentajes son sobre los ítems.
		List<BigDecimal> montos = new ArrayList<>(todas.stream().map(Entry::getValue).toList());
		montos.add(otrosConceptos.max(BigDecimal.ZERO));
		int[] porcentajes = Porcentajes.de(montos);
		List<Parte> partes = new ArrayList<>();
		for (int i = 0; i < todas.size(); i++) {
			partes.add(new Parte(todas.get(i).getKey(), todas.get(i).getValue(), porcentajes[i]));
		}
		return new GastoDelMes(facturado, partes, otrosConceptos, porcentajes[todas.size()]);
	}

	private static BigDecimal sumar(Iterable<BigDecimal> montos) {
		BigDecimal suma = BigDecimal.ZERO;
		for (BigDecimal m : montos) {
			suma = suma.add(m);
		}
		return suma;
	}

}
