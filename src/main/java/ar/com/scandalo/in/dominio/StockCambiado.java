package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Evento: cambió el stock o el mínimo de estos insumos (Observador, AN-1). Se publica dentro de la transacción
 * y solo con el plan avanzado.
 */
public record StockCambiado(UUID negocioId, List<Estado> insumos) {

	/** {@code stock} es null sin movimientos; {@code minimo}, si no se cargó. */
	public record Estado(UUID insumoId, String nombre, Unidad unidad, BigDecimal stock, BigDecimal minimo) {

		public boolean bajo() {
			return stock != null && minimo != null && stock.compareTo(minimo) < 0;
		}

	}

}
