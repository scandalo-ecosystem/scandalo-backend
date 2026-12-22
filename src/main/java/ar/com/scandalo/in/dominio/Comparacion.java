package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Precio actual de un insumo contra el que regía al empezar el período. {@code actual} es null si no
 * tuvo ningún precio nuevo en él: está sin actualizar (IN-3).
 */
public record Comparacion(UUID id, String nombre, Categoria categoria, BigDecimal referencia, BigDecimal actual) {

	public BigDecimal variacion() {
		return Variacion.entre(referencia, actual);
	}

	public boolean aumento() {
		BigDecimal v = variacion();
		return v != null && v.signum() > 0;
	}

}
