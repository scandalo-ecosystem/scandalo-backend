package ar.com.scandalo.rd.controlador;

import java.util.List;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.rd.dominio.CambioDeInsumo;
import ar.com.scandalo.rd.dominio.CambioDePlato;
import ar.com.scandalo.rd.dominio.PrecioRegistrado;
import ar.com.scandalo.rd.repositorio.RepositorioReportes.CostoRegistrado;
import ar.com.scandalo.rd.servicio.ExportadorReportes;
import ar.com.scandalo.rd.servicio.ExportadorReportes.Archivo;
import ar.com.scandalo.rd.servicio.ServicioReportes;
import ar.com.scandalo.rd.servicio.ServicioReportes.Compras;
import ar.com.scandalo.rd.servicio.ServicioReportes.Detalle;
import ar.com.scandalo.rd.servicio.ServicioReportes.DetalleProveedor;
import ar.com.scandalo.rd.servicio.ServicioReportes.Reporte;

/**
 * Pestaña «Reportes» (CU-30, RD-2, RD-3). {@code periodo}: mes-actual, mes-anterior, 6-meses o 12-meses. La lista
 * compara el comienzo con el final; el detalle trae los puntos del gráfico.
 */
@RestController
@RequestMapping("/reportes")
public class ReportesController {

	private static final MediaType XLSX = MediaType
		.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

	private static final String MES_ACTUAL = "mes-actual";

	private final ServicioReportes servicio;

	private final ExportadorReportes exportador;

	public ReportesController(ServicioReportes servicio, ExportadorReportes exportador) {
		this.servicio = servicio;
		this.exportador = exportador;
	}

	/** Con {@code ?formato=xlsx}, cualquiera de los tres como planilla (CU-31, RD-4). */
	@GetMapping(path = "/{tipo:costos-margenes|precios-insumos|compras-proveedor}", params = "formato")
	public ResponseEntity<byte[]> descargar(NegocioActivo negocio, @PathVariable String tipo,
			@RequestParam String formato, @RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		if (!"xlsx".equals(formato)) {
			throw new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of("formato"));
		}
		Archivo archivo = exportador.exportar(negocio, tipo, periodo);
		return ResponseEntity.ok()
			.contentType(XLSX)
			.header(HttpHeaders.CONTENT_DISPOSITION,
					ContentDisposition.attachment().filename(archivo.nombre()).build().toString())
			.header(HttpHeaders.CACHE_CONTROL, "no-store")
			.body(archivo.contenido());
	}

	@GetMapping(path = "/costos-margenes", params = "!formato")
	public Reporte<CambioDePlato> platos(NegocioActivo negocio, @RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		return servicio.platos(negocio, periodo);
	}

	@GetMapping("/costos-margenes/{id}")
	public Detalle<CostoRegistrado> plato(NegocioActivo negocio, @PathVariable UUID id,
			@RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		return servicio.plato(negocio, id, periodo);
	}

	@GetMapping(path = "/precios-insumos", params = "!formato")
	public Reporte<CambioDeInsumo> insumos(NegocioActivo negocio,
			@RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		return servicio.insumos(negocio, periodo);
	}

	@GetMapping("/precios-insumos/{id}")
	public Detalle<PrecioRegistrado> insumo(NegocioActivo negocio, @PathVariable UUID id,
			@RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		return servicio.insumo(negocio, id, periodo);
	}

	@GetMapping(path = "/compras-proveedor", params = "!formato")
	public Compras compras(NegocioActivo negocio, @RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		return servicio.compras(negocio, periodo);
	}

	@GetMapping("/compras-proveedor/{id}")
	public DetalleProveedor proveedor(NegocioActivo negocio, @PathVariable UUID id,
			@RequestParam(defaultValue = MES_ACTUAL) String periodo) {
		return servicio.proveedor(negocio, id, periodo);
	}

}
