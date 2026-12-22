package ar.com.scandalo.comun.dominio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

/** Reparto de un total en porcentajes enteros. */
public final class Porcentajes {

	private static final BigDecimal CIEN = BigDecimal.valueOf(100);

	private Porcentajes() {
	}

	/** Enteros que suman 100: lo que falta va a las partes con mayor resto. Todos cero si el total es cero. */
	public static int[] de(List<BigDecimal> partes) {
		int[] p = new int[partes.size()];
		BigDecimal total = partes.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
		if (total.signum() == 0) {
			return p;
		}
		BigDecimal[] restos = new BigDecimal[p.length];
		int falta = 100;
		for (int i = 0; i < p.length; i++) {
			BigDecimal[] division = partes.get(i).multiply(CIEN).divideAndRemainder(total);
			p[i] = division[0].setScale(0, RoundingMode.DOWN).intValueExact();
			restos[i] = division[1];
			falta -= p[i];
		}
		IntStream.range(0, p.length)
			.boxed()
			.sorted(Comparator.comparing((Integer i) -> restos[i]).reversed())
			.limit(falta)
			.forEach(i -> p[i]++);
		return p;
	}

}
