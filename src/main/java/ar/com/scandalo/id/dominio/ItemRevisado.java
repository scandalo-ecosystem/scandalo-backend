package ar.com.scandalo.id.dominio;

import java.math.BigDecimal;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Unidad;

/**
 * Renglón de un comprobante. {@code ingredienteId} es null hasta vincularlo; {@code excluido} lo deja
 * afuera de los costos (ID-3).
 */
public record ItemRevisado(String descripcion, BigDecimal cantidad, Unidad unidad, BigDecimal precio,
		BigDecimal subtotal, boolean dudoso, boolean excluido, UUID ingredienteId) {
}
