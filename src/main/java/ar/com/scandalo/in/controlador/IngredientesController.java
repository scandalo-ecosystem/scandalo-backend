package ar.com.scandalo.in.controlador;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.MovimientoStock;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.servicio.ServicioCostos;
import ar.com.scandalo.in.servicio.ServicioCostos.CambioDePrecio;
import ar.com.scandalo.in.servicio.ServicioIngredientes;
import ar.com.scandalo.in.servicio.ServicioIngredientes.Consulta;
import ar.com.scandalo.in.servicio.ServicioIngredientes.DatosIngrediente;
import ar.com.scandalo.in.servicio.ServicioIngredientes.InsumoListado;
import ar.com.scandalo.in.servicio.ServicioStock;

/** Pantalla Insumos (CU-17, IN-1, IN-2). */
@RestController
public class IngredientesController {

	/** Lo que ve cada rol en la lista. */
	public sealed interface Insumo permits InsumoConCosto, InsumoSinCosto {
	}

	/**
	 * Lo que hay de un insumo; {@code movido}, el día del último movimiento. Con el plan básico, {@code bajo}
	 * siempre es false.
	 */
	public record Existencia(BigDecimal cantidad, Instant movido, boolean bajo) {
	}

	/**
	 * Para el Dueño y el Encargado. El mínimo y el deseado viajan solo en el plan avanzado; {@code stock} es null
	 * sin movimientos.
	 */
	public record InsumoConCosto(UUID id, String nombre, String categoria, Unidad unidad, BigDecimal precio,
			Instant actualizado, boolean unidadFija, BigDecimal stockMinimo, BigDecimal stockDeseado,
			BigDecimal variacion, List<BigDecimal> evolucion, Existencia stock) implements Insumo {
	}

	/** Para el Cocinero: sin nada que muestre un costo (tabla 6.1, CP-11). */
	public record InsumoSinCosto(UUID id, String nombre, String categoria, Unidad unidad, Existencia stock)
			implements Insumo {
	}

	public record PaginaInsumos(List<Insumo> insumos, int total, boolean conStock) {
	}

	/** {@code minimo} viaja solo en el plan avanzado. */
	public record RespuestaStock(Unidad unidad, BigDecimal minimo, Existencia stock,
			List<MovimientoStock> movimientos, int total) {
	}

	public record Creado(UUID id) {
	}

	private final ServicioIngredientes ingredientes;

	private final ServicioCostos costos;

	private final ServicioStock stock;

	public IngredientesController(ServicioIngredientes ingredientes, ServicioCostos costos,
			ServicioStock stock) {
		this.ingredientes = ingredientes;
		this.costos = costos;
		this.stock = stock;
	}

	@GetMapping("/ingredientes")
	public PaginaInsumos listar(NegocioActivo negocio, @RequestParam(defaultValue = "") String buscar,
			@RequestParam(defaultValue = "") String categoria, @RequestParam(defaultValue = "1") int pagina,
			@RequestParam(defaultValue = "8") int tamano, @RequestParam(defaultValue = "") String orden,
			@RequestParam(defaultValue = "false") boolean bajo) {
		ServicioIngredientes.Pagina p = ingredientes.listar(negocio,
				new Consulta(buscar, categoria, orden, bajo, pagina, tamano));
		return new PaginaInsumos(p.insumos().stream().map(i -> para(negocio, i)).toList(), p.total(),
				p.conStock());
	}

	/** Stock y movimientos de un insumo (IN-4, RNF-12). */
	@GetMapping("/ingredientes/{id}/movimientos")
	public RespuestaStock movimientos(NegocioActivo negocio, @PathVariable UUID id,
			@RequestParam(defaultValue = "1") int pagina) {
		ServicioStock.Consulta c = stock.ver(negocio, id, pagina);
		return new RespuestaStock(c.insumo().unidad(),
				negocio.plan() == Plan.AVANZADO ? c.insumo().stockMinimo() : null, existencia(negocio, c.insumo()),
				c.movimientos(), c.total());
	}

	/** Las categorías propias del negocio; las de base las conoce la web. */
	@GetMapping("/ingredientes/categorias")
	public List<String> categorias(NegocioActivo negocio) {
		return ingredientes.categoriasPropias(negocio);
	}

	@PostMapping("/ingredientes")
	@ResponseStatus(HttpStatus.CREATED)
	public Creado crear(NegocioActivo negocio, @RequestBody DatosIngrediente datos) {
		return new Creado(ingredientes.crear(negocio, datos));
	}

	@PutMapping("/ingredientes/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void modificar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody DatosIngrediente datos) {
		ingredientes.modificar(negocio, id, datos);
	}

	@DeleteMapping("/ingredientes/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void eliminar(NegocioActivo negocio, @PathVariable UUID id) {
		ingredientes.eliminar(negocio, id);
	}

	/** Ajuste manual de varios precios juntos. */
	@PutMapping("/ingredientes/precios")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void ajustarPrecios(NegocioActivo negocio, @RequestBody List<CambioDePrecio> cambios) {
		costos.ajustar(negocio, cambios);
	}

	private static Insumo para(NegocioActivo negocio, InsumoListado listado) {
		Ingrediente i = listado.insumo();
		if (listado.evolucion() == null) {
			return new InsumoSinCosto(i.id(), i.nombre(), i.categoria(), i.unidad(), existencia(negocio, i));
		}
		boolean conStock = negocio.plan() == Plan.AVANZADO;
		return new InsumoConCosto(i.id(), i.nombre(), i.categoria(), i.unidad(), i.precio(), i.actualizado(),
				i.unidadFija() || i.stock() != null, conStock ? i.stockMinimo() : null, conStock ? i.stockDeseado() : null,
				listado.evolucion().variacion(), listado.evolucion().precios(), existencia(negocio, i));
	}

	private static Existencia existencia(NegocioActivo negocio, Ingrediente i) {
		return i.stock() == null ? null : new Existencia(i.stock(), i.movido(), ServicioStock.bajo(negocio, i));
	}

}
