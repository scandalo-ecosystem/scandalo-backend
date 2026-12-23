package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.UUID;

/** Lo que sumó un comprobante al stock de un insumo, lo que hay y lo que quedaría si se anula (ID-5). */
public record StockDeCompra(UUID ingredienteId, String nombre, Unidad unidad, BigDecimal sumado, BigDecimal vigente) {

	public BigDecimal alAnular() {
		return vigente.subtract(sumado);
	}

}
