package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Cambio de stock de un insumo, con lo que quedó y su origen (RNF-12). {@code usuario} es null si la cuenta ya
 * no existe.
 */
public record MovimientoStock(Instant fecha, TipoMovimiento tipo, BigDecimal cantidad, BigDecimal resultante,
		String motivo, String usuario, Comprobante comprobante) {

	/** Comprobante que lo originó; {@code tipo} es FACTURA o REMITO. */
	public record Comprobante(UUID id, String tipo, String numero, String proveedor) {
	}

	public MovimientoStock sinComprobante() {
		return new MovimientoStock(fecha, tipo, cantidad, resultante, motivo, usuario, null);
	}

}
