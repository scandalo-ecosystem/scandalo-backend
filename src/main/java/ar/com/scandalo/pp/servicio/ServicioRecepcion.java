package ar.com.scandalo.pp.servicio;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pp.dominio.EstadoPedido;
import ar.com.scandalo.pp.dominio.Pedido;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos.Pendiente;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores;

/** Recepción de un pedido con el comprobante de la mercadería (CU-16, PP-5). */
@Service
public class ServicioRecepcion {

	public static final String YA_NO_ESPERA = "Ese pedido ya se recibió o volvió a borrador. Elegí de nuevo a cuál corresponde.";

	/** Después de este tiempo sin llegar, un pedido no se ofrece ni avisa. */
	static final Duration ESPERA = Duration.ofDays(30);

	private final RepositorioPedidos pedidos;

	private final RepositorioProveedores proveedores;

	private final Clock reloj;

	public ServicioRecepcion(RepositorioPedidos pedidos, RepositorioProveedores proveedores, Clock reloj) {
		this.pedidos = pedidos;
		this.proveedores = proveedores;
		this.reloj = reloj;
	}

	/** Los enviados a ese proveedor que todavía no llegaron, del más nuevo al más viejo. */
	@Transactional(readOnly = true)
	public List<Pendiente> pendientes(NegocioActivo negocio, UUID proveedorId) {
		negocio.exigirRol(Rol.ENCARGADO);
		negocio.exigirPlanAvanzado();
		proveedores.buscar(negocio.negocioId(), proveedorId).orElseThrow(ServicioRecepcion::noExiste);
		return pedidos.pendientes(negocio.negocioId(), proveedorId, reloj.instant().minus(ESPERA));
	}

	/**
	 * Bloquea el pedido de un comprobante; va antes de bloquear los insumos. No exige que siga Enviado: un borrador
	 * de comprobante se puede guardar igual.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public Pedido tomar(NegocioActivo negocio, UUID pedidoId, UUID proveedorId) {
		negocio.exigirPlanAvanzado();
		return pedidos.bloquear(negocio.negocioId(), pedidoId)
			.filter(p -> p.proveedorId().equals(proveedorId))
			.orElseThrow(ServicioRecepcion::noExiste);
	}

	/**
	 * Completa el pedido ya bloqueado. {@code cantidades}: lo que trajo el comprobante, en la unidad de cada insumo;
	 * lo pedido que no figura queda en cero.
	 * @throws ErrorDeNegocio 409 si otra persona lo recibió o lo volvió a borrador
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void recibir(NegocioActivo negocio, Pedido pedido, Map<UUID, BigDecimal> cantidades) {
		if (pedido.estado() != EstadoPedido.ENVIADO) {
			throw new ErrorDeNegocio(409, YA_NO_ESPERA, List.of("pedido"));
		}
		pedidos.recibir(negocio.negocioId(), pedido, cantidades, reloj.instant());
	}

	/** Al anular el comprobante que lo completó, vuelve a Enviado. En cualquier plan, como la reversión del stock. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void anular(UUID negocioId, UUID comprobanteId) {
		pedidos.deshacerRecepcion(negocioId, comprobanteId);
	}

	private static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

}
