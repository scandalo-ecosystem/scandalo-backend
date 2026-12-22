package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.time.Instant;

/** Precio del historial con el anterior; {@code proveedor} es null en los ajustes manuales (IN-3). */
public record RenglonHistorial(Instant fecha, BigDecimal precio, BigDecimal anterior, OrigenPrecio origen,
		String proveedor) {

	public BigDecimal variacion() {
		return Variacion.entre(anterior, precio);
	}

}
