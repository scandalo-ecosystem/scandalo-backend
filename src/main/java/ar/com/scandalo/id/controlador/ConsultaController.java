package ar.com.scandalo.id.controlador;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.controlador.ComprobantesController.Origen;
import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.GastoDelMes;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.Ficha;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.Firma;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.ItemComprado;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.PedidoRecibido;
import ar.com.scandalo.id.repositorio.RepositorioConsulta.ProveedorConComprobantes;
import ar.com.scandalo.id.servicio.ServicioConsulta;
import ar.com.scandalo.id.servicio.ServicioConsulta.Detalle;
import ar.com.scandalo.in.dominio.PrecioDeCompra;
import ar.com.scandalo.in.dominio.StockDeCompra;
import ar.com.scandalo.in.dominio.Unidad;

/** Detalle y anulación de un comprobante, y gasto del mes (CU-12, ID-5). */
@RestController
public class ConsultaController {

	public record Item(String descripcion, BigDecimal cantidad, Unidad unidad, BigDecimal precio,
			BigDecimal subtotal, boolean excluido, String insumo) {
	}

	/** {@code alAnular}: el precio que quedaría si se anula; null, sin precio. */
	public record Precio(UUID insumoId, String insumo, Unidad unidad, BigDecimal registrado, BigDecimal vigente,
			BigDecimal alAnular) {
	}

	/** Lo que sumó al stock de un insumo, lo que hay y lo que quedaría si se anula. */
	public record Stock(UUID insumoId, String insumo, Unidad unidad, BigDecimal sumado, BigDecimal vigente,
			BigDecimal alAnular) {
	}

	/** {@code nombre} es null si la cuenta ya no existe. */
	public record Autor(String nombre, Instant momento) {
	}

	public record DetalleComprobante(EstadoComprobante estado, TipoComprobante tipo, Origen origen, Instant cargado,
			String proveedor, String cuit, String numero, LocalDate fecha, BigDecimal total, Autor confirmado,
			Autor anulado, List<Item> items, List<Precio> precios, List<Stock> stock, PedidoRecibido pedido) {
	}

	public record ParteGasto(String categoria, BigDecimal monto, int porcentaje) {
	}

	/** {@code otrosConceptos}: impuestos y lo facturado que no es de ningún insumo; negativo si son descuentos. */
	public record Gasto(BigDecimal total, List<ParteGasto> partes, BigDecimal otrosConceptos,
			int porcentajeOtrosConceptos) {
	}

	public record OpcionFiltro(UUID id, String razonSocial) {
	}

	private final ServicioConsulta consulta;

	public ConsultaController(ServicioConsulta consulta) {
		this.consulta = consulta;
	}

	@GetMapping("/comprobantes/{id}/detalle")
	public DetalleComprobante ver(NegocioActivo negocio, @PathVariable UUID id) {
		Detalle d = consulta.ver(negocio, id);
		Ficha f = d.ficha();
		return new DetalleComprobante(f.estado(), f.tipo(), Origen.segun(f.archivo()), f.cargado(), f.proveedor(),
				f.cuit(), f.numero(), f.fecha(), f.total(), para(f.confirmado()), para(f.anulado()),
				d.items().stream().map(ConsultaController::para).toList(),
				d.precios().stream().map(ConsultaController::para).toList(),
				d.stock().stream().map(ConsultaController::para).toList(), f.pedido());
	}

	@PostMapping("/comprobantes/{id}/anular")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void anular(NegocioActivo negocio, @PathVariable UUID id) {
		consulta.anular(negocio, id);
	}

	@GetMapping("/comprobantes/gasto")
	public Gasto gasto(NegocioActivo negocio) {
		GastoDelMes g = consulta.gasto(negocio);
		return new Gasto(g.total(),
				g.partes().stream().map(p -> new ParteGasto(p.categoria(), p.monto(), p.porcentaje())).toList(),
				g.otrosConceptos(), g.porcentajeOtrosConceptos());
	}

	/** Proveedores para el filtro de la lista. */
	@GetMapping("/comprobantes/proveedores")
	public List<OpcionFiltro> proveedores(NegocioActivo negocio) {
		return consulta.proveedores(negocio).stream().map(ConsultaController::para).toList();
	}

	private static OpcionFiltro para(ProveedorConComprobantes p) {
		return new OpcionFiltro(p.id(), p.razonSocial());
	}

	private static Autor para(Firma f) {
		return f == null ? null : new Autor(f.nombre(), f.momento());
	}

	private static Item para(ItemComprado i) {
		return new Item(i.descripcion(), i.cantidad(), i.unidad(), i.precio(), i.subtotal(), i.excluido(),
				i.insumo());
	}

	private static Stock para(StockDeCompra s) {
		return new Stock(s.ingredienteId(), s.nombre(), s.unidad(), s.sumado(), s.vigente(), s.alAnular());
	}

	private static Precio para(PrecioDeCompra p) {
		return new Precio(p.ingredienteId(), p.nombre(), p.unidad(), p.registrado(), p.vigente(), p.alAnular());
	}

}
