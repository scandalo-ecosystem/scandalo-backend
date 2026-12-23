package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Cambio de stock de un insumo, con lo que quedó y su origen (RNF-12). {@code usuario} es null si la cuenta ya
 * no existe.
 */
public record MovimientoStock(Instant fecha, TipoMovimiento tipo, BigDecimal cantidad, BigDecimal resultante,
		String motivo, String usuario, Comprobante comprobante, Venta venta) {

	/** Comprobante que lo originó; {@code tipo} es FACTURA o REMITO. */
	public record Comprobante(UUID id, String tipo, String numero, String proveedor) {
	}

	/** Plato vendido y a qué día corresponde. */
	public record Venta(String plato, LocalDate fecha) {
	}

	/** Sin la compra ni la venta: el Cocinero no las ve (CP-11). */
	public MovimientoStock sinOrigen() {
		return new MovimientoStock(fecha, tipo, cantidad, resultante, motivo, usuario, null, null);
	}

}
