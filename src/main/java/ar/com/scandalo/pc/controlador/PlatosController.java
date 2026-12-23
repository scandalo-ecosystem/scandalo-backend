package ar.com.scandalo.pc.controlador;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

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

import com.fasterxml.jackson.annotation.JsonUnwrapped;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.dominio.Escandallo;
import ar.com.scandalo.pc.dominio.ItemReceta;
import ar.com.scandalo.pc.dominio.Margen;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.dominio.Receta;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Afectados;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Tarjeta;
import ar.com.scandalo.pc.repositorio.RepositorioRecetas;
import ar.com.scandalo.pc.servicio.ServicioFotos;
import ar.com.scandalo.pc.servicio.ServicioPlatos;
import ar.com.scandalo.pc.servicio.ServicioPlatos.Consulta;
import ar.com.scandalo.pc.servicio.ServicioPlatos.DatosCalculo;
import ar.com.scandalo.pc.servicio.ServicioPlatos.DatosPlato;
import ar.com.scandalo.pc.servicio.ServicioRecalculo;
import ar.com.scandalo.pc.servicio.ServicioRecetas;

/** Pantallas Menú y Escandallo (CU-21, CU-23, PC-1, PC-2, PC-3, PC-5) y recetas para la cocina (CU-25, PC-7). */
@RestController
public class PlatosController {

	/** {@code margen} es null si falta el costo o el precio de carta. */
	public record PlatoListado(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String foto,
			BigDecimal costoPorPorcion, boolean conReceta, BigDecimal precioCarta, Margen margen) {
	}

	/** {@code insumo} es el nombre del insumo por el que se filtró, o null. */
	public record PaginaPlatos(List<PlatoListado> platos, int total, String insumo) {
	}

	public record Destacado(UUID id, String nombre, String foto, Margen margen) {
	}

	public record PanelesDeMargen(List<Destacado> menores, List<Destacado> mayores) {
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

	/** {@code diferencia} va en puntos de margen, contra el precio vigente. */
	public record CostosSimulados(@JsonUnwrapped Costos costos, Margen margen, Margen simulado,
			BigDecimal diferencia) {
	}

	public record PrecioCarta(BigDecimal precio) {
	}

	public record Insumos(List<UUID> insumos) {
	}

	/** {@code variacion} del costo por porción en 30 días, en porcentaje; null si no tiene costo. */
	public record PlatoDetalle(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String foto,
			int porciones, BigDecimal margenObjetivo, Costos costos, BigDecimal precioCarta, Instant precioDesde,
			Margen margen, BigDecimal variacion) {
	}

	/** Lo que recibe el Cocinero: ningún dato de costos, precios ni márgenes (PC-7, CP-11.2). */
	public record RecetaListada(UUID id, String nombre, CategoriaPlato categoria, String foto, boolean conReceta) {
	}

	public record PaginaRecetas(List<RecetaListada> platos, int total) {
	}

	/** {@code limpia} es lo que queda después de la merma; null si el insumo no tiene. */
	public record ItemDeCocina(String nombre, BigDecimal cantidad, Unidad unidad, BigDecimal limpia) {
	}

	public record RecetaDeCocina(UUID id, String nombre, CategoriaPlato categoria, String foto, int porciones,
			List<ItemDeCocina> items) {
	}

	public record Foto(String foto) {
	}

	private final ServicioPlatos platos;

	private final ServicioFotos fotos;

	private final ServicioRecalculo recalculo;

	private final ServicioRecetas recetas;

	public PlatosController(ServicioPlatos platos, ServicioFotos fotos, ServicioRecalculo recalculo,
			ServicioRecetas recetas) {
		this.platos = platos;
		this.recetas = recetas;
		this.recalculo = recalculo;
		this.fotos = fotos;
	}

	/** {@link PaginaPlatos}, o {@link PaginaRecetas} para el Cocinero. */
	@GetMapping("/platos")
	public Object listar(NegocioActivo negocio, @RequestParam(defaultValue = "") String buscar,
			@RequestParam(defaultValue = "") String categoria, @RequestParam(required = false) Boolean activo,
			@RequestParam(required = false) UUID insumo, @RequestParam(defaultValue = "") String orden,
			@RequestParam(defaultValue = "1") int pagina, @RequestParam(defaultValue = "8") int tamano) {
		Consulta consulta = new Consulta(buscar, categoria, activo, insumo, orden, pagina, tamano);
		return gestiona(negocio) ? platos(negocio, consulta) : recetas(negocio, consulta);
	}

	private static boolean gestiona(NegocioActivo negocio) {
		return negocio.rol().alcanza(Rol.ENCARGADO);
	}

	private PaginaRecetas recetas(NegocioActivo negocio, Consulta consulta) {
		ServicioRecetas.Pagina p = recetas.listar(negocio, consulta);
		Map<String, String> enlaces = enlaces(p.platos(), RepositorioRecetas.Tarjeta::rutaFoto);
		return new PaginaRecetas(p.platos()
			.stream()
			.map(t -> new RecetaListada(t.id(), t.nombre(), t.categoria(), enlace(enlaces, t.rutaFoto()),
					t.conReceta()))
			.toList(), p.total());
	}

	private PaginaPlatos platos(NegocioActivo negocio, Consulta consulta) {
		ServicioPlatos.Pagina p = platos.listar(negocio, consulta);
		Map<String, String> enlaces = enlaces(p.platos(), Tarjeta::rutaFoto);
		return new PaginaPlatos(p.platos()
			.stream()
			.map(t -> new PlatoListado(t.id(), t.nombre(), t.categoria(), t.activo(), enlace(enlaces, t.rutaFoto()),
					t.costoPorPorcion(), t.conReceta(), t.precioCarta(), t.margen()))
			.toList(), p.total(), p.insumo());
	}

	@GetMapping("/platos/margenes")
	public PanelesDeMargen margenes(NegocioActivo negocio) {
		ServicioPlatos.Destacados d = platos.destacados(negocio);
		Map<String, String> enlaces = enlaces(
				Stream.concat(d.menores().stream(), d.mayores().stream()).toList(), Tarjeta::rutaFoto);
		return new PanelesDeMargen(destacados(d.menores(), enlaces), destacados(d.mayores(), enlaces));
	}

	/** Los platos que se recalculan si cambia el precio de esos insumos (PC-4). */
	@PostMapping("/platos/afectados")
	public Afectados afectados(NegocioActivo negocio, @RequestBody Insumos datos) {
		return recalculo.afectados(negocio, datos.insumos());
	}

	/** Fija el precio de carta: solo el Dueño (CU-23). */
	@PutMapping("/platos/{id}/precio-carta")
	public PlatoDetalle cambiarPrecio(NegocioActivo negocio, @PathVariable UUID id, @RequestBody PrecioCarta datos) {
		platos.cambiarPrecio(negocio, id, datos.precio());
		return ver(negocio, id);
	}

	/** {@link PlatoDetalle}, o {@link RecetaDeCocina} para el Cocinero. */
	@GetMapping("/platos/{id}")
	public Object abrir(NegocioActivo negocio, @PathVariable UUID id) {
		return gestiona(negocio) ? ver(negocio, id) : receta(recetas.ver(negocio, id));
	}

	private RecetaDeCocina receta(Receta r) {
		return new RecetaDeCocina(r.id(), r.nombre(), r.categoria(),
				enlace(enlaces(List.of(r), Receta::rutaFoto), r.rutaFoto()), r.porciones(),
				r.renglones()
					.stream()
					.map(i -> new ItemDeCocina(i.insumo(), i.cantidad(), i.unidad(), i.limpia()))
					.toList());
	}

	private PlatoDetalle ver(NegocioActivo negocio, UUID id) {
		Plato plato = platos.ver(negocio, id);
		return detalle(plato, platos.variacion(negocio, plato));
	}

	/** Costos de la receta que se está cargando, sin guardar nada. */
	@PostMapping("/platos/calculo")
	public CostosSimulados calcular(NegocioActivo negocio, @RequestBody DatosCalculo datos) {
		ServicioPlatos.Calculo c = platos.calcular(negocio, datos);
		return new CostosSimulados(costos(c.escandallo()), c.vigente(), c.simulado(), c.diferencia());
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

	private PlatoDetalle detalle(Plato p, BigDecimal variacion) {
		Escandallo e = p.escandallo();
		Map<String, String> enlaces = enlaces(List.of(p), Plato::rutaFoto);
		return new PlatoDetalle(p.id(), p.nombre(), p.categoria(), p.activo(), enlace(enlaces, p.rutaFoto()),
				e.porciones(), e.margenObjetivo(), costos(e), p.precioCarta(), p.precioDesde(), p.margen(), variacion);
	}

	private static Costos costos(Escandallo e) {
		return new Costos(e.costo(), e.costoPorPorcion(), e.precioSugerido(),
				e.items().stream().map(i -> item(e, i)).toList());
	}

	private static ItemCosteado item(Escandallo e, ItemReceta i) {
		return new ItemCosteado(i.insumo().id(), i.insumo().nombre(), i.insumo().unidad(), i.insumo().precio(),
				i.cantidad(), i.unidad(), i.merma(), i.cantidadNeta(), i.costo(), e.peso(i));
	}

	private <T> Map<String, String> enlaces(List<T> platos, Function<T, String> ruta) {
		return fotos.enlaces(platos.stream().map(ruta).filter(Objects::nonNull).toList());
	}

	private static List<Destacado> destacados(List<Tarjeta> platos, Map<String, String> enlaces) {
		return platos.stream()
			.map(t -> new Destacado(t.id(), t.nombre(), enlace(enlaces, t.rutaFoto()), t.margen()))
			.toList();
	}

	private static String enlace(Map<String, String> enlaces, String ruta) {
		return ruta == null ? null : enlaces.get(ruta);
	}

}
