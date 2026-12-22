package ar.com.scandalo.id.dominio;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;

import ar.com.scandalo.comun.dominio.Porcentajes;
import ar.com.scandalo.in.dominio.Categoria;

/** Gasto del mes repartido por categoría: las tres mayores y el resto en OTROS (CU-12, Figma 06). */
public record GastoDelMes(BigDecimal total, List<Parte> partes) {

	private static final int A_LA_VISTA = 3;

	public record Parte(Categoria categoria, BigDecimal monto, int porcentaje) {
	}

	public static GastoDelMes de(Map<Categoria, BigDecimal> gastos) {
		List<Entry<Categoria, BigDecimal>> mayores = gastos.entrySet()
			.stream()
			.filter(g -> g.getKey() != Categoria.OTROS && g.getValue().signum() > 0)
			.sorted(Entry.<Categoria, BigDecimal>comparingByValue(Comparator.reverseOrder())
				.thenComparing(Entry.comparingByKey()))
			.limit(A_LA_VISTA)
			.toList();
		BigDecimal total = sumar(gastos.values());
		List<Entry<Categoria, BigDecimal>> todas = new ArrayList<>(mayores);
		BigDecimal otros = total.subtract(sumar(mayores.stream().map(Entry::getValue).toList()));
		if (otros.signum() > 0) {
			todas.add(Map.entry(Categoria.OTROS, otros));
		}
		int[] porcentajes = Porcentajes.de(todas.stream().map(Entry::getValue).toList());
		List<Parte> partes = new ArrayList<>();
		for (int i = 0; i < todas.size(); i++) {
			partes.add(new Parte(todas.get(i).getKey(), todas.get(i).getValue(), porcentajes[i]));
		}
		return new GastoDelMes(total, partes);
	}

	private static BigDecimal sumar(Iterable<BigDecimal> montos) {
		BigDecimal suma = BigDecimal.ZERO;
		for (BigDecimal m : montos) {
			suma = suma.add(m);
		}
		return suma;
	}

}
