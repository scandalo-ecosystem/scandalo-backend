package ar.com.scandalo.pp.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Unidad;

/** Pedido a un proveedor (PP-3, PP-4). La entrega, el pago y las observaciones son null si no se cargaron. */
public record Pedido(UUID id, UUID proveedorId, EstadoPedido estado, CanalEnvio canal, BigDecimal total,
		LocalDate entrega, FormaPago pago, String observaciones, Instant creado, Instant enviado,
		List<Renglon> renglones) {

	/** {@code precio} es el último pagado cuando se guardó, por la unidad del insumo; null si no tenía. */
	public record Renglon(UUID ingredienteId, String nombre, Unidad unidad, BigDecimal cantidad, BigDecimal precio) {
	}

}
