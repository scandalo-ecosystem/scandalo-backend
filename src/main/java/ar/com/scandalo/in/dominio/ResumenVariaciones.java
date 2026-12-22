package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import ar.com.scandalo.comun.dominio.Porcentajes;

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
		int[] p = Porcentajes.de(Arrays.stream(n).mapToObj(BigDecimal::valueOf).toList());
		return new ResumenVariaciones(new Parte(n[0], p[0]), new Parte(n[1], p[1]), new Parte(n[2], p[2]),
				new Parte(n[3], p[3]), insumos.size());
	}

}
