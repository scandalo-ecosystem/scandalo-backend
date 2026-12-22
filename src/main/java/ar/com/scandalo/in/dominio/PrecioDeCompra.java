package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Precio que dejó un comprobante en un insumo y qué pasa si se anula (ID-5). {@code vigente} y
 * {@code alAnular} son null cuando el insumo no tiene precio.
 */
public record PrecioDeCompra(UUID ingredienteId, String nombre, Unidad unidad, BigDecimal registrado,
		BigDecimal vigente, BigDecimal alAnular) {
}
