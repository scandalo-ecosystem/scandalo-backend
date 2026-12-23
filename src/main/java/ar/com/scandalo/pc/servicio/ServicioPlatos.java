package ar.com.scandalo.pc.servicio;

import static ar.com.scandalo.in.servicio.ServicioHistorial.PERIODO;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.dominio.Variacion;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.dominio.Escandallo;
import ar.com.scandalo.pc.dominio.InsumoUsado;
import ar.com.scandalo.pc.dominio.ItemReceta;
import ar.com.scandalo.pc.dominio.Margen;
import ar.com.scandalo.pc.dominio.MargenesCambiados;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.dominio.PlatoEliminado;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Filtro;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Orden;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Tarjeta;

/** Platos, su escandallo (CU-21, PC-1, PC-2, PC-3) y su precio de carta (CU-23, PC-5). */
@Service
public class ServicioPlatos {

	public static final String FALTA_NOMBRE = "Escribí el nombre del plato.";

	public static final String NOMBRE_LARGO = "El nombre puede tener hasta 120 caracteres.";

	public static final String NOMBRE_REPETIDO = "Ya tenés un plato con ese nombre.";

	public static final String PORCIONES_INVALIDAS = "Las porciones tienen que ser 1 o más.";

	public static final String MARGEN_INVALIDO = "El margen tiene que estar entre 0% y 95%.";

	public static final String CANTIDAD_INVALIDA = "La cantidad tiene que ser mayor que cero.";

	public static final String MERMA_INVALIDA = "La merma tiene que estar entre 0% y 99%.";

	public static final String PRECIO_INVALIDO = "El precio tiene que ser mayor que cero.";

	public static final String CON_VENTAS = "No se puede eliminar porque tiene ventas registradas. Podés marcarlo como inactivo.";

	/** Margen de un plato nuevo si el Dueño no eligió otro. */
	static final BigDecimal MARGEN_INICIAL = new BigDecimal("65.00");

	static final int LARGO_NOMBRE = 120;

	static final int ITEMS_MAXIMOS = 100;

	static final int TAMANO_MAXIMO = 200;

	/** Platos en cada panel de menor y mayor margen. */
	static final int DESTACADOS = 3;

	public record DatosItem(UUID ingredienteId, BigDecimal cantidad, String unidad, BigDecimal merma) {
	}

	/** Lo que manda la web. {@code margenObjetivo} y {@code activo} en null dejan el que estaba. */
	public record DatosPlato(String nombre, String categoria, Boolean activo, BigDecimal porciones,
			BigDecimal margenObjetivo, List<DatosItem> items) {
	}

	/** Receta que se está cargando: cualquier número puede faltar. {@code precioNuevo} es el que se simula. */
	public record DatosCalculo(BigDecimal porciones, BigDecimal margenObjetivo, List<DatosItem> items,
			BigDecimal precioCarta, BigDecimal precioNuevo) {
	}

	/** {@code diferencia}: puntos de margen del precio simulado contra el vigente; null si falta uno. */
	public record Calculo(Escandallo escandallo, Margen vigente, Margen simulado, BigDecimal diferencia) {
	}

	/** Cada lista empieza por su extremo. */
	public record Destacados(List<Tarjeta> menores, List<Tarjeta> mayores) {
	}

	/** {@code insumo} deja solo los platos que lo usan; null no filtra. */
	public record Consulta(String buscar, String categoria, Boolean activo, UUID insumo, String orden, int pagina,
			int tamano) {
	}

	/** {@code insumo} es el nombre del insumo por el que se filtró, o null. */
	public record Pagina(List<Tarjeta> platos, int total, String insumo) {
	}

	private final RepositorioPlatos platos;

	private final Clock reloj;

	private final ApplicationEventPublisher eventos;

	public ServicioPlatos(RepositorioPlatos platos, Clock reloj, ApplicationEventPublisher eventos) {
		this.platos = platos;
		this.eventos = eventos;
		this.reloj = reloj;
	}

	@Transactional(readOnly = true)
	public Pagina listar(NegocioActivo negocio, Consulta c) {
		negocio.exigirRol(Rol.ENCARGADO);
		Filtro filtro = filtro(c);
		String insumo = c.insumo() == null ? null
				: platos.insumos(negocio.negocioId(), List.of(c.insumo()))
					.stream()
					.findFirst()
					.orElseThrow(ServicioPlatos::noExiste)
					.nombre();
		return new Pagina(
				platos.listar(negocio.negocioId(), filtro, c.tamano(), (c.pagina() - 1L) * c.tamano()),
				platos.contar(negocio.negocioId(), filtro), insumo);
	}

	static Filtro filtro(Consulta c) {
		if (c.pagina() < 1 || c.tamano() < 1 || c.tamano() > TAMANO_MAXIMO) {
			throw invalido("pagina");
		}
		return new Filtro(limpiar(c.buscar()),
				vacio(c.categoria()) ? null : valor(CategoriaPlato.class, c.categoria(), "categoria"), c.activo(),
				c.insumo(),
				vacio(c.orden()) ? Orden.NOMBRE : valor(Orden.class, c.orden().toUpperCase(Locale.ROOT), "orden"));
	}

	/** Platos activos con menor y mayor margen. Si son pocos se reparten, sin repetir ninguno. */
	@Transactional(readOnly = true)
	public Destacados destacados(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		List<Tarjeta> extremos = platos.extremos(negocio.negocioId(), DESTACADOS);
		int menores = (extremos.size() + 1) / 2;
		return new Destacados(extremos.subList(0, menores), extremos.subList(menores, extremos.size()).reversed());
	}

	@Transactional(readOnly = true)
	public Plato ver(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		return platos.buscar(negocio.negocioId(), id).orElseThrow(ServicioPlatos::noExiste);
	}

	/** Cuánto varió el costo por porción en 30 días, en porcentaje, o null si no tiene costo (PC-4). */
	@Transactional(readOnly = true)
	public BigDecimal variacion(NegocioActivo negocio, Plato plato) {
		BigDecimal hoy = plato.escandallo().costoPorPorcion();
		return hoy == null ? null
				: Variacion.entre(platos.costoEn(negocio.negocioId(), plato.id(), reloj.instant().minus(PERIODO)), hoy);
	}

	/** Costos de una receta sin guardarla, para mostrarlos mientras se carga (PC-2). */
	@Transactional(readOnly = true)
	public Calculo calcular(NegocioActivo negocio, DatosCalculo d) {
		negocio.exigirRol(Rol.ENCARGADO);
		List<DatosItem> items = items(d.items());
		Map<UUID, InsumoUsado> insumos = porId(platos.insumos(negocio.negocioId(), ids(items)));
		Escandallo e = enRango(new Escandallo(d.porciones() == null ? null : porciones(d.porciones()),
				d.margenObjetivo() == null ? null : margen(d.margenObjetivo()), receta(items, insumos, true)));
		Margen vigente = e.margen(d.precioCarta() == null ? null : precio(d.precioCarta()));
		Margen simulado = e.margen(d.precioNuevo() == null ? null : precio(d.precioNuevo()));
		return new Calculo(e, vigente, simulado,
				vigente == null || simulado == null ? null : simulado.real().subtract(vigente.real()));
	}

	@Transactional
	public UUID crear(NegocioActivo negocio, DatosPlato d) {
		negocio.exigirRol(Rol.ENCARGADO);
		BigDecimal margen = margenPermitido(negocio, d.margenObjetivo(), MARGEN_INICIAL);
		Plato plato = validar(negocio, UUID.randomUUID(), d, margen, d.activo() == null || d.activo(), null);
		guardar(negocio, plato, true);
		return plato.id();
	}

	@Transactional
	public void modificar(NegocioActivo negocio, UUID id, DatosPlato d) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		// Primero los insumos y después el plato: el orden de siempre, para no trabarse con otra operación.
		platos.bloquearInsumos(n, ids(items(d.items())));
		Plato actual = platos.bloquear(n, id).orElseThrow(ServicioPlatos::noExiste);
		BigDecimal margen = margenPermitido(negocio, d.margenObjetivo(), actual.escandallo().margenObjetivo());
		Plato nuevo = validar(negocio, id, d, margen, d.activo() == null ? actual.activo() : d.activo(), actual);
		guardar(negocio, nuevo, false);
		if (nuevo.activo() != actual.activo() || !Objects.equals(nuevo.margen(), actual.margen())
				|| margen.compareTo(actual.escandallo().margenObjetivo()) != 0) {
			eventos.publishEvent(new MargenesCambiados(n, List.of(nuevo)));
		}
	}

	/** Fija el precio de carta (CU-23): solo el Dueño (tabla 6.1). El mismo precio no cambia nada. */
	@Transactional
	public void cambiarPrecio(NegocioActivo negocio, UUID id, BigDecimal pedido) {
		negocio.exigirRol(Rol.DUENO);
		BigDecimal precio = precio(pedido);
		UUID n = negocio.negocioId();
		Plato actual = platos.bloquear(n, id).orElseThrow(ServicioPlatos::noExiste);
		if (actual.precioCarta() != null && precio.compareTo(actual.precioCarta()) == 0) {
			return;
		}
		platos.cambiarPrecio(n, id, precio);
		List<Plato> cambiado = List.of(ver(negocio, id));
		platos.registrarHistorial(n, cambiado);
		eventos.publishEvent(new MargenesCambiados(n, cambiado));
	}

	/** Copia la receta, la categoría, las porciones y el margen; no la foto ni el precio de carta. */
	@Transactional
	public UUID duplicar(NegocioActivo negocio, UUID id) {
		Plato original = ver(negocio, id);
		List<ItemReceta> items = original.escandallo().items();
		Map<UUID, InsumoUsado> insumos = porId(platos.bloquearInsumos(negocio.negocioId(),
				items.stream().map(i -> i.insumo().id()).distinct().toList()));
		Escandallo copia = new Escandallo(original.escandallo().porciones(), original.escandallo().margenObjetivo(),
				items.stream()
					.map(i -> new ItemReceta(insumos.get(i.insumo().id()), i.cantidad(), i.unidad(), i.merma()))
					.toList());
		Plato plato = new Plato(UUID.randomUUID(), nombreDeCopia(negocio, original.nombre()), original.categoria(),
				true, null, enRango(copia), null, null);
		guardar(negocio, plato, true);
		return plato.id();
	}

	/**
	 * Elimina un plato sin ventas, con su receta y su historial.
	 * @return la ruta de su foto, para borrarla después, o null
	 * @throws ErrorDeNegocio 409 tiene ventas
	 */
	@Transactional
	public String eliminar(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		Plato plato = platos.bloquear(negocio.negocioId(), id).orElseThrow(ServicioPlatos::noExiste);
		if (platos.tieneVentas(negocio.negocioId(), id)) {
			throw new ErrorDeNegocio(409, CON_VENTAS);
		}
		platos.eliminar(negocio.negocioId(), id);
		eventos.publishEvent(new PlatoEliminado(negocio.negocioId(), id));
		return plato.rutaFoto();
	}

	static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

	private void guardar(NegocioActivo negocio, Plato plato, boolean nuevo) {
		UUID n = negocio.negocioId();
		if (platos.existeNombre(n, plato.nombre(), plato.id())) {
			throw repetido();
		}
		try {
			if (nuevo) {
				platos.insertar(n, plato);
			}
			else {
				platos.modificar(n, plato);
			}
		}
		catch (DuplicateKeyException e) {
			// Dos altas a la vez pasan la búsqueda previa; la restricción única frena la segunda.
			throw repetido();
		}
		platos.registrarHistorial(n, List.of(plato));
	}

	/** Solo el Dueño cambia el margen objetivo (tabla 6.1). Sin margen, queda el que había. */
	private static BigDecimal margenPermitido(NegocioActivo negocio, BigDecimal pedido, BigDecimal actual) {
		if (pedido == null) {
			return actual;
		}
		BigDecimal margen = margen(pedido);
		if (margen.compareTo(actual) != 0) {
			negocio.exigirRol(Rol.DUENO);
		}
		return margen;
	}

	/** {@code actual} es el plato que se modifica, o null si es nuevo: el precio de carta queda como estaba. */
	private Plato validar(NegocioActivo negocio, UUID id, DatosPlato d, BigDecimal margen, boolean activo,
			Plato actual) {
		String nombre = limpiar(d.nombre());
		if (nombre.isEmpty()) {
			throw new ErrorDeNegocio(400, FALTA_NOMBRE, List.of("nombre"));
		}
		if (nombre.length() > LARGO_NOMBRE) {
			throw new ErrorDeNegocio(400, NOMBRE_LARGO, List.of("nombre"));
		}
		CategoriaPlato categoria = categoria(d.categoria());
		int porciones = porciones(d.porciones());
		List<DatosItem> items = items(d.items());
		Map<UUID, InsumoUsado> insumos = porId(platos.bloquearInsumos(negocio.negocioId(), ids(items)));
		return new Plato(id, nombre, categoria, activo, null,
				enRango(new Escandallo(porciones, margen, receta(items, insumos, false))),
				actual == null ? null : actual.precioCarta(), actual == null ? null : actual.precioDesde());
	}

	/** {@code borrador}: la cantidad puede faltar. */
	private static List<ItemReceta> receta(List<DatosItem> datos, Map<UUID, InsumoUsado> insumos,
			boolean borrador) {
		List<ItemReceta> receta = new ArrayList<>();
		for (int i = 0; i < datos.size(); i++) {
			DatosItem d = datos.get(i);
			String campo = "items[" + i + "].";
			InsumoUsado insumo = insumos.get(d.ingredienteId());
			if (insumo == null) {
				throw noExiste();
			}
			Unidad unidad = vacio(d.unidad()) ? insumo.unidad() : valor(Unidad.class, d.unidad(), campo + "unidad");
			if (!unidad.esCompatible(insumo.unidad())) {
				throw invalido(campo + "unidad");
			}
			BigDecimal cantidad = d.cantidad() == null && borrador ? null : cantidad(d.cantidad(), campo + "cantidad");
			BigDecimal merma = d.merma() == null ? BigDecimal.ZERO
					: porcentaje(d.merma(), 99, MERMA_INVALIDA, campo + "merma");
			receta.add(new ItemReceta(insumo, cantidad, unidad, merma));
		}
		return receta;
	}

	/** Un costo que no entra en su columna es un error de carga. */
	private static Escandallo enRango(Escandallo e) {
		if (!entra(e)) {
			throw invalido("items");
		}
		return e;
	}

	/** Si todos sus importes entran en las columnas. */
	static boolean entra(Escandallo e) {
		return Stream.concat(Stream.of(e.costo(), e.precioSugerido()), e.items().stream().map(ItemReceta::costo))
			.filter(Objects::nonNull)
			.allMatch(v -> Decimales.monto(v).isPresent());
	}

	/** «Milanesa (copia)», «Milanesa (copia 2)»…: el primero libre. */
	private String nombreDeCopia(NegocioActivo negocio, String original) {
		String base = original.replaceFirst(" \\(copia(?: \\d+)?\\)$", "");
		for (int n = 1;; n++) {
			String sufijo = n == 1 ? " (copia)" : " (copia " + n + ")";
			String nombre = base.substring(0, Math.min(base.length(), LARGO_NOMBRE - sufijo.length())).strip() + sufijo;
			if (!platos.existeNombre(negocio.negocioId(), nombre, null)) {
				return nombre;
			}
		}
	}

	private static List<DatosItem> items(List<DatosItem> datos) {
		List<DatosItem> items = datos == null ? List.of() : datos;
		if (items.size() > ITEMS_MAXIMOS || items.stream().anyMatch(i -> i == null || i.ingredienteId() == null)) {
			throw invalido("items");
		}
		return items;
	}

	private static List<UUID> ids(List<DatosItem> items) {
		return items.stream().map(DatosItem::ingredienteId).distinct().toList();
	}

	private static Map<UUID, InsumoUsado> porId(List<InsumoUsado> insumos) {
		return insumos.stream().collect(Collectors.toMap(InsumoUsado::id, Function.identity()));
	}

	private static int porciones(BigDecimal valor) {
		// El tamaño se mira primero: 1e999999999 agotaría la memoria al expandirse.
		if (valor == null || valor.scale() > 30 || valor.precision() - (long) valor.scale() > 9
				|| valor.stripTrailingZeros().scale() > 0 || valor.signum() <= 0) {
			throw new ErrorDeNegocio(400, PORCIONES_INVALIDAS, List.of("porciones"));
		}
		return valor.intValueExact();
	}

	static BigDecimal precio(BigDecimal valor) {
		if (valor == null || valor.signum() <= 0) {
			throw new ErrorDeNegocio(400, PRECIO_INVALIDO, List.of("precio"));
		}
		BigDecimal precio = Decimales.monto(valor).orElseThrow(() -> invalido("precio"));
		if (precio.signum() == 0) {
			throw new ErrorDeNegocio(400, PRECIO_INVALIDO, List.of("precio"));
		}
		return precio;
	}

	private static BigDecimal margen(BigDecimal valor) {
		return porcentaje(valor, 95, MARGEN_INVALIDO, "margenObjetivo");
	}

	private static BigDecimal porcentaje(BigDecimal valor, int maximo, String mensaje, String campo) {
		if (valor.scale() > 30 || valor.signum() < 0 || valor.compareTo(BigDecimal.valueOf(maximo)) > 0) {
			throw new ErrorDeNegocio(400, mensaje, List.of(campo));
		}
		return valor.setScale(2, RoundingMode.HALF_UP);
	}

	private static BigDecimal cantidad(BigDecimal valor, String campo) {
		if (valor == null || valor.signum() <= 0) {
			throw new ErrorDeNegocio(400, CANTIDAD_INVALIDA, List.of(campo));
		}
		BigDecimal cantidad = Decimales.cantidad(valor).orElseThrow(() -> invalido(campo));
		if (cantidad.signum() == 0) {
			throw new ErrorDeNegocio(400, CANTIDAD_INVALIDA, List.of(campo));
		}
		return cantidad;
	}

	private static ErrorDeNegocio repetido() {
		return new ErrorDeNegocio(409, NOMBRE_REPETIDO, List.of("nombre"));
	}

	static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

	/** Sin elegir queda en Otros. */
	static CategoriaPlato categoria(String texto) {
		return vacio(texto) ? CategoriaPlato.OTROS : valor(CategoriaPlato.class, texto, "categoria");
	}

	private static boolean vacio(String texto) {
		return texto == null || texto.isBlank();
	}

	static String limpiar(String texto) {
		return texto == null ? "" : texto.strip().replaceAll("\\s+", " ");
	}

	private static <E extends Enum<E>> E valor(Class<E> tipo, String texto, String campo) {
		return Arrays.stream(tipo.getEnumConstants())
			.filter(e -> e.name().equals(texto))
			.findFirst()
			.orElseThrow(() -> invalido(campo));
	}

}
