package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/** Cuántos insumos aumentaron, bajaron, siguen igual o están sin actualizar en el período (IN-3). */
public record ResumenVariaciones(Parte aumentaron, Parte disminuyeron, Parte sinCambios, Parte sinActualizar,
		int total) {

	public record Parte(int cantidad, int porcentaje) {
	}

	public static ResumenVariaciones de(List<Comparacion> insumos) {
		int[] n = new int[4];
		for (Comparacion c : insumos) {
			BigDecimal v = c.variacion();
			n[v == null ? 3 : v.signum() > 0 ? 0 : v.signum() < 0 ? 1 : 2]++;
		}
		int[] p = porcentajes(n, insumos.size());
		return new ResumenVariaciones(new Parte(n[0], p[0]), new Parte(n[1], p[1]), new Parte(n[2], p[2]),
				new Parte(n[3], p[3]), insumos.size());
	}

	/** Enteros que suman 100: lo que falta va a las partes con mayor resto. */
	private static int[] porcentajes(int[] cantidades, int total) {
		int[] p = new int[cantidades.length];
		if (total == 0) {
			return p;
		}
		int falta = 100;
		for (int i = 0; i < p.length; i++) {
			p[i] = cantidades[i] * 100 / total;
			falta -= p[i];
		}
		IntStream.range(0, p.length)
			.boxed()
			.sorted(Comparator.comparing((Integer i) -> -(cantidades[i] * 100 % total)))
			.limit(falta)
			.forEach(i -> p[i]++);
		return p;
	}

}
