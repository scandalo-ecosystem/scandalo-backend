package ar.com.scandalo.id.servicio;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.GastoDelMes;
import ar.com.scandalo.id.repositorio.RepositorioConsulta;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.Anulado;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.Ficha;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.ItemComprado;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.ProveedorConComprobantes;
import ar.com.scandalo.in.dominio.PrecioDeCompra;
import ar.com.scandalo.in.dominio.StockDeCompra;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.Comprado;
import ar.com.scandalo.in.servicio.ServicioCostos;
import ar.com.scandalo.in.servicio.ServicioStock;
import ar.com.scandalo.pp.servicio.ServicioRecepcion;

/** Consulta y anulación de comprobantes confirmados (CU-12, ID-5, RNF-12). */
@Service
public class ServicioConsulta {

	public static final String SIN_CONFIRMAR = "Este comprobante todavía no está confirmado.";

	public static final String NO_SE_ANULA = "Solo podés anular un comprobante confirmado.";

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	public record Detalle(Ficha ficha, List<ItemComprado> items, List<PrecioDeCompra> precios,
			List<StockDeCompra> stock) {
	}

	private final RepositorioConsulta consulta;

	private final RepositorioIngredientes ingredientes;

	private final ServicioCostos costos;

	private final ServicioStock stock;

	private final ServicioRecepcion recepcion;

	private final Clock reloj;

	public ServicioConsulta(RepositorioConsulta consulta, RepositorioIngredientes ingredientes, ServicioCostos costos,
			ServicioStock stock, ServicioRecepcion recepcion, Clock reloj) {
		this.consulta = consulta;
		this.ingredientes = ingredientes;
		this.costos = costos;
		this.stock = stock;
		this.recepcion = recepcion;
		this.reloj = reloj;
	}

	/** @throws ErrorDeNegocio 409 si nunca se confirmó: esos se abren en la revisión */
	@Transactional(readOnly = true)
	public Detalle ver(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		Ficha ficha = consulta.buscar(n, id).orElseThrow(ServicioConsulta::noExiste);
		if (ficha.estado() != EstadoComprobante.CONFIRMADO && ficha.estado() != EstadoComprobante.ANULADO) {
			throw new ErrorDeNegocio(409, SIN_CONFIRMAR);
		}
		return new Detalle(ficha, consulta.items(n, id), costos.preciosDe(n, id), stock.entradasDe(n, id));
	}

	/**
	 * Deshace la confirmación, todo o nada: el comprobante queda «Anulado» y cada insumo vuelve a su costo
	 * anterior, salvo que ya tenga uno más nuevo, descuenta el stock que sumó (CP-06.1) y el pedido que
	 * completó vuelve a Enviado (PP-5).
	 * @throws ErrorDeNegocio 409 si no está confirmado
	 */
	@Transactional
	public void anular(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		// Primero el comprobante, después el pedido y sus insumos, igual que al confirmar.
		Anulado anulado = consulta.anular(n, id, negocio.usuarioId())
			.orElseThrow(() -> consulta.buscar(n, id).isEmpty() ? noExiste() : new ErrorDeNegocio(409, NO_SE_ANULA));
		if (anulado.pedidoId() != null) {
			recepcion.anular(n, id);
		}
		// Van todos los insumos del comprobante, también los que solo sumaron stock.
		List<Comprado> compra = ingredientes.bloquearLosDe(n, id);
		costos.anularCompra(n, id);
		stock.anularCompra(negocio, compra, id);
	}

	/** Gasto del mes en curso, según el calendario de Argentina. */
	@Transactional(readOnly = true)
	public GastoDelMes gasto(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		LocalDate mes = LocalDate.now(reloj.withZone(ZONA)).withDayOfMonth(1);
		LocalDate siguiente = mes.plusMonths(1);
		return GastoDelMes.de(consulta.facturado(negocio.negocioId(), mes, siguiente),
				consulta.gastos(negocio.negocioId(), mes, siguiente));
	}

	@Transactional(readOnly = true)
	public List<ProveedorConComprobantes> proveedores(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		return consulta.proveedores(negocio.negocioId());
	}

	private static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

}
