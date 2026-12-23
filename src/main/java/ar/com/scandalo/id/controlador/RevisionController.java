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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.controlador.ComprobantesController.Origen;
import ar.com.scandalo.id.dominio.ItemRevisado;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.id.repositorio.RepositorioRevision.Encabezado;
import ar.com.scandalo.id.repositorio.RepositorioRevision.InsumoVinculable;
import ar.com.scandalo.id.servicio.ServicioRevision;
import ar.com.scandalo.id.servicio.ServicioRevision.DatosRevision;
import ar.com.scandalo.id.servicio.ServicioRevision.ItemSugerido;
import ar.com.scandalo.id.servicio.ServicioRevision.Revision;
import ar.com.scandalo.in.dominio.Unidad;

/** Pantalla «Revisar» y carga a mano (CU-10, CU-11, ID-3, ID-4). */
@RestController
public class RevisionController {

	public record ProveedorInactivo(UUID id, String razonSocial) {
	}

	public record Item(String descripcion, BigDecimal cantidad, Unidad unidad, BigDecimal precio,
			BigDecimal subtotal, boolean dudoso, boolean excluido, UUID ingredienteId, UUID sugerido) {
	}

	/**
	 * {@code repetido}: día en que ya se había cargado el mismo comprobante; {@code aMano}: no hay datos
	 * leídos, los completa el usuario (ID-4).
	 */
	public record ComprobantePorRevisar(TipoComprobante tipo, Origen origen, Instant cargado, UUID proveedorId,
			String proveedorLeido, String cuitLeido, ProveedorInactivo inactivo, String numero, LocalDate fecha,
			BigDecimal total, BigDecimal impuestos, List<String> dudas, LocalDate repetido, List<Item> items,
			List<InsumoVinculable> insumos, boolean aMano, UUID pedidoId) {
	}

	public record Creado(UUID id) {
	}

	private final ServicioRevision revision;

	public RevisionController(ServicioRevision revision) {
		this.revision = revision;
	}

	@GetMapping("/comprobantes/{id}")
	public ComprobantePorRevisar ver(NegocioActivo negocio, @PathVariable UUID id,
			@RequestParam(required = false) UUID proveedorId) {
		return para(revision.ver(negocio, id, proveedorId));
	}

	@GetMapping("/comprobantes/nuevo")
	public ComprobantePorRevisar nuevo(NegocioActivo negocio) {
		return para(revision.nuevo(negocio));
	}

	@PostMapping("/comprobantes/manuales")
	@ResponseStatus(HttpStatus.CREATED)
	public Creado crear(NegocioActivo negocio, @RequestBody DatosRevision datos) {
		return new Creado(revision.crear(negocio, datos));
	}

	@PostMapping("/comprobantes/manuales/confirmar")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void crearConfirmado(NegocioActivo negocio, @RequestBody DatosRevision datos) {
		revision.crearConfirmado(negocio, datos);
	}

	private static ComprobantePorRevisar para(Revision r) {
		Encabezado e = r.encabezado();
		return new ComprobantePorRevisar(e.tipo(), Origen.segun(e.archivo()), e.cargado(), r.proveedorId(),
				e.proveedorLeido(), e.cuitLeido(),
				r.inactivo() == null ? null : new ProveedorInactivo(r.inactivo().id(), r.inactivo().razonSocial()),
				e.numero(), e.fecha(), e.total(), e.impuestos(), e.dudas(), r.repetido(),
				r.items().stream().map(RevisionController::para).toList(), r.insumos(), e.aMano(), e.pedidoId());
	}

	@PutMapping("/comprobantes/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void guardar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosRevision datos) {
		revision.guardar(negocio, id, datos);
	}

	@PostMapping("/comprobantes/{id}/confirmar")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void confirmar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosRevision datos) {
		revision.confirmar(negocio, id, datos);
	}

	private static Item para(ItemSugerido s) {
		ItemRevisado i = s.item();
		return new Item(i.descripcion(), i.cantidad(), i.unidad(), i.precio(), i.subtotal(), i.dudoso(),
				i.excluido(), i.ingredienteId(), s.sugerido());
	}

}
