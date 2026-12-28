package ar.com.scandalo.comun.repositorio;

import java.util.List;
import java.util.function.Function;

/**
 * Muchas filas en una sola consulta, con {@code unnest} y un arreglo de textos por columna: la base está lejos del
 * backend y de a una tardarían demasiado (RNF-01).
 */
public final class Columnas {

	private Columnas() {
	}

	public static <T> String[] textos(List<T> filas, Function<T, Object> dato) {
		return filas.stream().map(dato).map(d -> d == null ? null : d.toString()).toArray(String[]::new);
	}

}
