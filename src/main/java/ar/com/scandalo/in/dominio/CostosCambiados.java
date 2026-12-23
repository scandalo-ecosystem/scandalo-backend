package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Evento: cambió el costo vigente de estos insumos (Observador, PC-4, AN-1). Se publica una vez por operación,
 * al final y dentro de su transacción, con los insumos ya bloqueados: si quien lo escucha falla, tampoco
 * cambia el costo. {@code comprobanteId} es null en un ajuste manual.
 */
public record CostosCambiados(UUID negocioId, Motivo motivo, UUID comprobanteId, List<Cambio> cambios) {

	public enum Motivo {

		AJUSTE, FACTURA, ANULACION

	}

	/** {@code anterior} y {@code nuevo} son null cuando el insumo no tenía o quedó sin precio. */
	public record Cambio(UUID insumoId, String nombre, Unidad unidad, BigDecimal anterior, BigDecimal nuevo) {
	}

	public Set<UUID> insumos() {
		return cambios.stream().map(Cambio::insumoId).collect(Collectors.toSet());
	}

}
