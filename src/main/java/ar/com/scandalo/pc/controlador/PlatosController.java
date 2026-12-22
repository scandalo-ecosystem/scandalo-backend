package ar.com.scandalo.pc.controlador;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.dominio.Escandallo;
import ar.com.scandalo.pc.dominio.ItemReceta;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Tarjeta;
import ar.com.scandalo.pc.servicio.ServicioFotos;
import ar.com.scandalo.pc.servicio.ServicioPlatos;
import ar.com.scandalo.pc.servicio.ServicioPlatos.Consulta;
import ar.com.scandalo.pc.servicio.ServicioPlatos.DatosCalculo;
import ar.com.scandalo.pc.servicio.ServicioPlatos.DatosPlato;

/** Pantallas Menú y Escandallo (CU-21, PC-1, PC-2, PC-3). */
@RestController
public class PlatosController {

	public record PlatoListado(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String foto,
			BigDecimal costoPorPorcion, boolean conReceta) {
	}

	public record PaginaPlatos(List<PlatoListado> platos, int total) {
	}

	/** {@code precio} es el costo vigente por {@code unidadInsumo}; null si el insumo no tiene. */
	public record ItemCosteado(UUID ingredienteId, String nombre, Unidad unidadInsumo, BigDecimal precio,
			BigDecimal cantidad, Unidad unidad, BigDecimal merma, BigDecimal neta, BigDecimal costo,
			BigDecimal peso) {
	}

	/** Los costos son null sin receta o si falta el precio de un insumo. */
	public record Costos(BigDecimal costo, BigDecimal costoPorPorcion, BigDecimal precioSugerido,
			List<ItemCosteado> items) {
	}

	public record PlatoDetalle(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String foto,
			int porciones, BigDecimal margenObjetivo, Costos costos) {
	}

	public record Foto(String foto) {
	}

	private final ServicioPlatos platos;

	private final ServicioFotos fotos;

	public PlatosController(ServicioPlatos platos, ServicioFotos fotos) {
		this.platos = platos;
		this.fotos = fotos;
	}

	@GetMapping("/platos")
	public PaginaPlatos listar(NegocioActivo negocio, @RequestParam(defaultValue = "") String buscar,
			@RequestParam(defaultValue = "") String categoria, @RequestParam(required = false) Boolean activo,
			@RequestParam(defaultValue = "1") int pagina, @RequestParam(defaultValue = "8") int tamano) {
		ServicioPlatos.Pagina p = platos.listar(negocio, new Consulta(buscar, categoria, activo, pagina, tamano));
		Map<String, String> enlaces = fotos
			.enlaces(p.platos().stream().map(Tarjeta::rutaFoto).filter(Objects::nonNull).toList());
		return new PaginaPlatos(p.platos()
			.stream()
			.map(t -> new PlatoListado(t.id(), t.nombre(), t.categoria(), t.activo(), enlace(enlaces, t.rutaFoto()),
					t.costoPorPorcion(), t.conReceta()))
			.toList(), p.total());
	}

	@GetMapping("/platos/{id}")
	public PlatoDetalle ver(NegocioActivo negocio, @PathVariable UUID id) {
		return detalle(platos.ver(negocio, id));
	}

	/** Costos de la receta que se está cargando, sin guardar nada. */
	@PostMapping("/platos/calculo")
	public Costos calcular(NegocioActivo negocio, @RequestBody DatosCalculo datos) {
		return costos(platos.calcular(negocio, datos));
	}

	@PostMapping("/platos")
	@ResponseStatus(HttpStatus.CREATED)
	public PlatoDetalle crear(NegocioActivo negocio, @RequestBody DatosPlato datos) {
		return ver(negocio, platos.crear(negocio, datos));
	}

	@PutMapping("/platos/{id}")
	public PlatoDetalle modificar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosPlato datos) {
		platos.modificar(negocio, id, datos);
		return ver(negocio, id);
	}

	@PostMapping("/platos/{id}/duplicar")
	@ResponseStatus(HttpStatus.CREATED)
	public PlatoDetalle duplicar(NegocioActivo negocio, @PathVariable UUID id) {
		return ver(negocio, platos.duplicar(negocio, id));
	}

	@DeleteMapping("/platos/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void eliminar(NegocioActivo negocio, @PathVariable UUID id) {
		fotos.borrar(platos.eliminar(negocio, id));
	}

	@PutMapping(path = "/platos/{id}/foto", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public Foto cambiarFoto(NegocioActivo negocio, @PathVariable UUID id, @RequestParam MultipartFile foto) {
		String ruta = fotos.cambiar(negocio, id, foto.getResource());
		return new Foto(fotos.enlaces(List.of(ruta)).get(ruta));
	}

	@DeleteMapping("/platos/{id}/foto")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void quitarFoto(NegocioActivo negocio, @PathVariable UUID id) {
		fotos.quitar(negocio, id);
	}

	private PlatoDetalle detalle(Plato p) {
		Escandallo e = p.escandallo();
		Map<String, String> enlaces = fotos.enlaces(p.rutaFoto() == null ? List.of() : List.of(p.rutaFoto()));
		return new PlatoDetalle(p.id(), p.nombre(), p.categoria(), p.activo(), enlace(enlaces, p.rutaFoto()),
				e.porciones(), e.margenObjetivo(), costos(e));
	}

	private static Costos costos(Escandallo e) {
		return new Costos(e.costo(), e.costoPorPorcion(), e.precioSugerido(),
				e.items().stream().map(i -> item(e, i)).toList());
	}

	private static ItemCosteado item(Escandallo e, ItemReceta i) {
		return new ItemCosteado(i.insumo().id(), i.insumo().nombre(), i.insumo().unidad(), i.insumo().precio(),
				i.cantidad(), i.unidad(), i.merma(), i.cantidadNeta(), i.costo(), e.peso(i));
	}

	private static String enlace(Map<String, String> enlaces, String ruta) {
		return ruta == null ? null : enlaces.get(ruta);
	}

}
