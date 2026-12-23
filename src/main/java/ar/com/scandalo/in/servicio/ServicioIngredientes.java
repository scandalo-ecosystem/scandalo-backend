package ar.com.scandalo.in.servicio;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.InsumoEliminado;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.DatosGuardados;
import ar.com.scandalo.in.servicio.ServicioHistorial.Evolucion;

/** Alta, edición, eliminación y consulta de ingredientes (CU-17, IN-1). */
@Service
public class ServicioIngredientes {

	public static final String FALTA_NOMBRE = "Escribí el nombre del insumo.";

	public static final String NOMBRE_LARGO = "El nombre puede tener hasta 120 caracteres.";

	public static final String FALTA_UNIDAD = "Elegí la unidad.";

	public static final String NOMBRE_REPETIDO = "Ya tenés un insumo con ese nombre.";

	public static final String UNIDAD_FIJA = "No se puede cambiar la unidad porque el insumo ya tiene precios o está en una receta o en un pedido.";

	public static final String UNIDAD_CON_STOCK = "No se puede cambiar la unidad porque el insumo ya tiene stock registrado.";

	public static final String STOCK_INVALIDO = "El stock deseado no puede ser menor que el mínimo.";

	public static final String CON_COMPRAS = "No se puede eliminar porque tiene compras registradas.";

	public static final String CON_PEDIDOS = "No se puede eliminar porque está en un pedido a un proveedor.";

	public static final String CATEGORIA_LARGA = "El nombre de la categoría puede tener hasta 40 caracteres.";

	public static final int TAMANO_MAXIMO = 200;

	/** Datos del formulario tal como llegan de la web; {@code stockActual}, solo si se carga lo que ya había. */
	public record DatosIngrediente(String nombre, String categoria, String unidad, BigDecimal precio,
			BigDecimal stockMinimo, BigDecimal stockDeseado, BigDecimal stockActual) {
	}

	/** {@code evolucion} es null para el Cocinero, que no ve costos. */
	public record InsumoListado(Ingrediente insumo, Evolucion evolucion) {
	}

	/** {@code conStock}: si corresponde mostrar el stock (IN-4, SG-8). */
	public record Pagina(List<InsumoListado> insumos, int total, boolean conStock) {
	}

	/** Filtros de la lista tal como llegan; {@code orden} vacío es por nombre; {@code bajo}, solo con stock bajo. */
	public record Consulta(String buscar, String categoria, String orden, boolean bajo, int pagina, int tamano) {
	}

	/** Solo los que aumentaron en 30 días, de mayor a menor (IN-3). */
	public static final String POR_AUMENTO = "aumento";

	private final RepositorioIngredientes ingredientes;

	private final ServicioCostos costos;

	private final ServicioHistorial historial;

	private final ServicioStock stock;

	private final ApplicationEventPublisher eventos;

	public ServicioIngredientes(RepositorioIngredientes ingredientes, ServicioCostos costos,
			ServicioHistorial historial, ServicioStock stock, ApplicationEventPublisher eventos) {
		this.ingredientes = ingredientes;
		this.costos = costos;
		this.historial = historial;
		this.stock = stock;
		this.eventos = eventos;
	}

	/** Lista para cualquier rol; el controlador le saca los costos al Cocinero (CP-11). */
	@Transactional(readOnly = true)
	public Pagina listar(NegocioActivo negocio, Consulta c) {
		if (c.pagina() < 1 || c.tamano() < 1 || c.tamano() > TAMANO_MAXIMO) {
			throw invalido("pagina");
		}
		if (!vacio(c.orden()) && !POR_AUMENTO.equals(c.orden())) {
			throw invalido("orden");
		}
		if (c.bajo()) {
			negocio.exigirPlanAvanzado();
			if (!vacio(c.orden())) {
				throw invalido("orden");
			}
		}
		boolean conStock = stock.seMuestra(negocio);
		String categoria = vacio(c.categoria()) ? null : c.categoria();
		String buscar = limpiar(c.buscar());
		long desde = (c.pagina() - 1L) * c.tamano();
		if (vacio(c.orden())) {
			return new Pagina(
					conEvolucion(negocio,
							ingredientes.listar(negocio.negocioId(), buscar, categoria, c.bajo(), c.tamano(), desde)),
					ingredientes.contar(negocio.negocioId(), buscar, categoria, c.bajo()), conStock);
		}
		List<UUID> aumentos = historial.aumentos(negocio, buscar, categoria);
		List<UUID> pagina = aumentos.stream().skip(desde).limit(c.tamano()).toList();
		List<Ingrediente> insumos = ingredientes.buscar(negocio.negocioId(), pagina)
			.stream()
			.sorted(Comparator.comparing(i -> pagina.indexOf(i.id())))
			.toList();
		return new Pagina(conEvolucion(negocio, insumos), aumentos.size(), conStock);
	}

	private List<InsumoListado> conEvolucion(NegocioActivo negocio, List<Ingrediente> insumos) {
		if (!negocio.rol().alcanza(Rol.ENCARGADO)) {
			return insumos.stream().map(i -> new InsumoListado(i, null)).toList();
		}
		Map<UUID, Evolucion> evoluciones = historial.evoluciones(negocio,
				insumos.stream().map(Ingrediente::id).toList());
		return insumos.stream()
			.map(i -> new InsumoListado(i, evoluciones.getOrDefault(i.id(), Evolucion.SIN_ACTUALIZAR)))
			.toList();
	}

	/** Las que creó el negocio y tienen algún insumo, por orden alfabético; sirven a cualquier rol. */
	@Transactional(readOnly = true)
	public List<String> categoriasPropias(NegocioActivo negocio) {
		return ingredientes.categorias(negocio.negocioId())
			.stream()
			.filter(c -> !Categoria.esDeBase(c))
			.sorted(String.CASE_INSENSITIVE_ORDER)
			.toList();
	}

	/** Alta; el precio, si viene, es el primer renglón del historial. */
	@Transactional
	public UUID crear(NegocioActivo negocio, DatosIngrediente d) {
		exigirPermisos(negocio, d);
		DatosGuardados datos = validar(negocio, d);
		BigDecimal precio = d.precio() == null ? null : ServicioCostos.validar(d.precio());
		exigirNombreLibre(negocio, datos.nombre(), null);
		UUID id = guardar(() -> ingredientes.insertar(negocio.negocioId(), datos));
		if (precio != null) {
			ajustar(negocio, id, precio);
		}
		if (d.stockActual() != null) {
			stock.cargarInicial(negocio, id, d.stockActual());
		}
		return id;
	}

	@Transactional
	public void modificar(NegocioActivo negocio, UUID id, DatosIngrediente d) {
		exigirPermisos(negocio, d);
		DatosGuardados datos = validar(negocio, d);
		ingredientes.bloquear(negocio.negocioId(), id).orElseThrow(ServicioIngredientes::noExiste);
		// Se lee después de bloquearlo: otra operación pudo darle su primer precio o su primer movimiento.
		Ingrediente actual = ingredientes.buscar(negocio.negocioId(), List.of(id)).getFirst();
		// Un insumo con precio no vuelve a quedar sin precio.
		BigDecimal precio = d.precio() == null && actual.precio() == null ? null
				: ServicioCostos.validar(d.precio());
		if (actual.unidad() != datos.unidad() && actual.unidadFija()) {
			throw new ErrorDeNegocio(409, UNIDAD_FIJA, List.of("unidad"));
		}
		if (actual.unidad() != datos.unidad() && actual.stock() != null) {
			throw new ErrorDeNegocio(409, UNIDAD_CON_STOCK, List.of("unidad"));
		}
		exigirNombreLibre(negocio, datos.nombre(), id);
		DatosGuardados finales = negocio.plan() == Plan.AVANZADO ? datos
				: new DatosGuardados(datos.nombre(), datos.categoria(), datos.unidad(), actual.stockMinimo(),
						actual.stockDeseado());
		guardar(() -> {
			ingredientes.modificar(negocio.negocioId(), id, finales);
			return id;
		});
		if (precio != null) {
			ajustar(negocio, id, precio);
		}
		if (d.stockActual() != null) {
			stock.cargarInicial(negocio, id, d.stockActual());
		}
		else if (negocio.plan() == Plan.AVANZADO) {
			stock.revisarMinimo(negocio, id);
		}
	}

	/**
	 * Elimina un insumo sin recetas, compras ni pedidos, junto con sus ajustes manuales.
	 * @throws ErrorDeNegocio 409 está en algún plato o en un pedido, o tiene compras
	 */
	@Transactional
	public void eliminar(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		ingredientes.bloquear(negocio.negocioId(), id).orElseThrow(ServicioIngredientes::noExiste);
		List<String> platos = ingredientes.platosQueLoUsan(negocio.negocioId(), id);
		if (!platos.isEmpty()) {
			throw new ErrorDeNegocio(409,
					"No se puede eliminar porque está en estos platos: " + String.join(", ", platos) + ".", platos);
		}
		if (ingredientes.tieneCompras(negocio.negocioId(), id)) {
			throw new ErrorDeNegocio(409, CON_COMPRAS);
		}
		if (ingredientes.tienePedidos(negocio.negocioId(), id)) {
			throw new ErrorDeNegocio(409, CON_PEDIDOS);
		}
		ingredientes.eliminar(negocio.negocioId(), id);
		eventos.publishEvent(new InsumoEliminado(negocio.negocioId(), id));
	}

	static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

	static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

	/** El stock es del plan avanzado (tabla 6.2). */
	private static void exigirPermisos(NegocioActivo negocio, DatosIngrediente d) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (d.stockMinimo() != null || d.stockDeseado() != null || d.stockActual() != null) {
			negocio.exigirPlanAvanzado();
		}
	}

	private void ajustar(NegocioActivo negocio, UUID id, BigDecimal precio) {
		costos.actualizar(negocio.negocioId(), id, precio, negocio.usuarioId());
	}

	private void exigirNombreLibre(NegocioActivo negocio, String nombre, UUID excepto) {
		if (ingredientes.existeNombre(negocio.negocioId(), nombre, excepto)) {
			throw repetido();
		}
	}

	/** Dos altas a la vez pasan la búsqueda previa; la restricción única frena la segunda. */
	private static UUID guardar(Supplier<UUID> guardado) {
		try {
			return guardado.get();
		}
		catch (DuplicateKeyException e) {
			throw repetido();
		}
	}

	private static ErrorDeNegocio repetido() {
		return new ErrorDeNegocio(409, NOMBRE_REPETIDO, List.of("nombre"));
	}

	private DatosGuardados validar(NegocioActivo negocio, DatosIngrediente d) {
		String nombre = limpiar(d.nombre());
		if (nombre.isEmpty()) {
			throw new ErrorDeNegocio(400, FALTA_NOMBRE, List.of("nombre"));
		}
		if (nombre.length() > 120) {
			throw new ErrorDeNegocio(400, NOMBRE_LARGO, List.of("nombre"));
		}
		if (vacio(d.unidad())) {
			throw new ErrorDeNegocio(400, FALTA_UNIDAD, List.of("unidad"));
		}
		Unidad unidad = valor(Unidad.class, d.unidad(), "unidad");
		String categoria = categoria(negocio, d.categoria());
		BigDecimal minimo = stock(d.stockMinimo(), "stockMinimo");
		BigDecimal deseado = stock(d.stockDeseado(), "stockDeseado");
		if (minimo != null && deseado != null && deseado.compareTo(minimo) < 0) {
			throw new ErrorDeNegocio(400, STOCK_INVALIDO, List.of("stockDeseado"));
		}
		return new DatosGuardados(nombre, categoria, unidad, minimo, deseado);
	}

	/** Reusa la que ya existe; si no hay, es una categoría propia nueva con ese nombre. */
	private String categoria(NegocioActivo negocio, String texto) {
		String nombre = limpiar(texto);
		if (nombre.isEmpty()) {
			return Categoria.OTROS;
		}
		return Categoria.existente(nombre, categoriasPropias(negocio)).orElseGet(() -> {
			if (nombre.length() > Categoria.LARGO_MAXIMO) {
				throw new ErrorDeNegocio(400, CATEGORIA_LARGA, List.of("categoria"));
			}
			return nombre;
		});
	}

	private static BigDecimal stock(BigDecimal valor, String campo) {
		if (valor == null) {
			return null;
		}
		if (valor.signum() < 0) {
			throw invalido(campo);
		}
		return Decimales.cantidad(valor).orElseThrow(() -> invalido(campo));
	}

	private static boolean vacio(String texto) {
		return texto == null || texto.isBlank();
	}

	private static String limpiar(String texto) {
		return texto == null ? "" : texto.strip().replaceAll("\\s+", " ");
	}

	private static <E extends Enum<E>> E valor(Class<E> tipo, String texto, String campo) {
		return Arrays.stream(tipo.getEnumConstants())
			.filter(e -> e.name().equals(texto))
			.findFirst()
			.orElseThrow(() -> invalido(campo));
	}

}
