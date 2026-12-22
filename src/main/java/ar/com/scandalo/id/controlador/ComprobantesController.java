package ar.com.scandalo.id.controlador;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.id.repositorio.RepositorioComprobantes.Renglon;
import ar.com.scandalo.id.servicio.ServicioComprobantes;
import ar.com.scandalo.id.servicio.ServicioComprobantes.Pagina;

/** Pantalla Facturas (CU-08, ID-1, ID-5). */
@RestController
public class ComprobantesController {

	/** De dónde salió, como lo muestra la lista. */
	public enum Origen {

		PDF, IMAGEN, MANUAL;

		/** Según la ruta del original; null si se cargó a mano. */
		static Origen segun(String archivo) {
			return archivo == null ? MANUAL : archivo.endsWith(".pdf") ? PDF : IMAGEN;
		}

	}

	public record Cargados(List<UUID> ids) {
	}

	public record RenglonComprobante(UUID id, TipoComprobante tipo, String numero, String proveedor, String cuit,
			String rubro, LocalDate fecha, BigDecimal total, EstadoComprobante estado, String motivo,
			Origen origen, Instant cargado) {
	}

	public record PaginaComprobantes(List<RenglonComprobante> comprobantes, int encontrados) {
	}

	public record Enlace(String url) {
	}

	private final ServicioComprobantes comprobantes;

	public ComprobantesController(ServicioComprobantes comprobantes) {
		this.comprobantes = comprobantes;
	}

	@PostMapping(path = "/comprobantes", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.ACCEPTED)
	public Cargados cargar(NegocioActivo negocio, @RequestParam(defaultValue = "") String tipo,
			@RequestParam(required = false) UUID proveedorId,
			@RequestParam(required = false) List<MultipartFile> archivos) {
		return new Cargados(comprobantes.cargar(negocio, tipo, proveedorId,
				archivos == null ? List.of() : archivos.stream().map(MultipartFile::getResource).toList()));
	}

	@GetMapping("/comprobantes")
	public PaginaComprobantes listar(NegocioActivo negocio, @RequestParam(defaultValue = "") String buscar,
			@RequestParam(defaultValue = "") String estado,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate desde,
			@RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate hasta,
			@RequestParam(required = false) UUID proveedorId, @RequestParam(defaultValue = "1") int pagina) {
		Pagina p = comprobantes.listar(negocio, buscar, estado, desde, hasta, proveedorId, pagina);
		return new PaginaComprobantes(p.comprobantes().stream().map(ComprobantesController::para).toList(),
				p.encontrados());
	}

	@GetMapping("/comprobantes/{id}/archivo")
	public Enlace archivo(NegocioActivo negocio, @PathVariable UUID id) {
		return new Enlace(comprobantes.enlace(negocio, id));
	}

	@DeleteMapping("/comprobantes/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void descartar(NegocioActivo negocio, @PathVariable UUID id) {
		comprobantes.descartar(negocio, id);
	}

	private static RenglonComprobante para(Renglon r) {
		return new RenglonComprobante(r.id(), r.tipo(), r.numero(), r.proveedor(), r.cuit(), r.rubro(), r.fecha(),
				r.total(), r.estado(), r.motivo(), Origen.segun(r.archivo()), r.cargado());
	}

}
