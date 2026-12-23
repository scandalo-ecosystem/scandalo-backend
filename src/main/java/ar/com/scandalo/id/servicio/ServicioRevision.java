package ar.com.scandalo.id.servicio;

import static ar.com.scandalo.in.repositorio.RepositorioIngredientes.ORDEN_DE_BLOQUEO;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import ar.com.scandalo.comun.dominio.Cuit;
import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.dominio.ComprobanteResuelto;
import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.ItemRevisado;
import ar.com.scandalo.id.dominio.PreciosDeFactura;
import ar.com.scandalo.id.dominio.Sugerencias;
import ar.com.scandalo.id.dominio.Sugerencias.Candidato;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.id.repositorio.RepositorioComprobantes;
import ar.com.scandalo.id.repositorio.RepositorioRevision;
import ar.com.scandalo.id.repositorio.RepositorioRevision.DatosGuardados;
import ar.com.scandalo.id.repositorio.RepositorioRevision.Encabezado;
import ar.com.scandalo.id.repositorio.RepositorioRevision.InsumoVinculable;
import ar.com.scandalo.id.repositorio.RepositorioRevision.Parecido;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.servicio.ServicioCostos;
import ar.com.scandalo.in.servicio.ServicioStock;
import ar.com.scandalo.pp.dominio.Pedido;
import ar.com.scandalo.pp.dominio.Proveedor;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores;
import ar.com.scandalo.pp.servicio.ServicioRecepcion;

/** Revisión y confirmación de un comprobante: nada cambia costos hasta confirmar (CU-10, ID-3). */
@Service
public class ServicioRevision {

	public static final String NO_SE_REVISA = "Este comprobante ya no está por revisar.";

	public static final String FALTA_PROVEEDOR = "Elegí el proveedor.";

	public static final String FALTA_NUMERO = "Escribí el número del comprobante.";

	public static final String FECHA_INVALIDA = "Revisá la fecha: no puede faltar ni ser futura.";

	public static final String FALTA_TOTAL = "Escribí el total de la factura.";

	public static final String SIN_ITEMS = "Tiene que quedar al menos un ítem en el comprobante.";

	public static final String SIN_VINCULAR = "Hay ítems sin vincular: elegí el insumo de cada uno o dejalo afuera.";

	public static final String FALTA_CANTIDAD = "Completá la cantidad y la unidad de cada ítem.";

	public static final String FALTA_PRECIO = "Completá el precio de cada ítem.";

	public static final String OTRA_UNIDAD = "Hay ítems con una unidad que no se puede convertir a la de su insumo.";

	/** Detalle del 409 que pide {@code yaEntro}. */
	public static final String YA_ENTRO = "yaEntro";

	private static final int ITEMS_MAXIMOS = 300;

	private static final int DIAS_ENTRE_PARECIDOS = 30;

	/** Los que tienen error se completan a mano (ID-2.2). */
	private static final Set<EstadoComprobante> REVISABLES = EnumSet.of(EstadoComprobante.POR_REVISAR,
			EstadoComprobante.CON_ERROR);

	private static final Set<String> CAMPOS = Set.of("tipo", "proveedor", "cuit", "numero", "fecha", "total",
			"items");

	private static final LocalDate PRIMERA_FECHA = LocalDate.of(2000, 1, 1);

	/** Los comprobantes llevan fecha argentina, sin hora. */
	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

	/** Renglón tal como llega de la web. */
	public record DatosItem(String descripcion, BigDecimal cantidad, String unidad, BigDecimal precio,
			BigDecimal subtotal, boolean dudoso, boolean excluido, UUID ingredienteId) {
	}

	/**
	 * Lo que se ve en la pantalla; {@code dudas}, los campos que siguen resaltados; {@code yaEntro}, si la
	 * mercadería ya sumó stock con otro comprobante, null mientras no se preguntó; {@code pedidoId}, el
	 * pedido al que corresponde, o null (PP-5).
	 */
	public record DatosRevision(String tipo, UUID proveedorId, String numero, LocalDate fecha, BigDecimal total,
			List<String> dudas, List<DatosItem> items, Boolean yaEntro, UUID pedidoId) {
	}

	/** {@code sugerido} solo viene si el renglón no está vinculado. */
	public record ItemSugerido(ItemRevisado item, UUID sugerido) {
	}

	/**
	 * {@code proveedorId} es un proveedor activo o null; {@code inactivo}, el que habría que activar;
	 * {@code repetido}, el día en que se cargó el mismo comprobante.
	 */
	public record Revision(Encabezado encabezado, UUID proveedorId, Proveedor inactivo, LocalDate repetido,
			List<ItemSugerido> items, List<InsumoVinculable> insumos) {
	}

	private record Validados(DatosGuardados datos, List<ItemRevisado> items, Boolean yaEntro) {
	}

	private final RepositorioRevision revision;

	private final RepositorioComprobantes comprobantes;

	private final RepositorioProveedores proveedores;

	private final RepositorioIngredientes ingredientes;

	private final ServicioCostos costos;

	private final ServicioStock stock;

	private final ServicioRecepcion recepcion;

	private final Clock reloj;

	private final ApplicationEventPublisher eventos;

	private final TransactionTemplate transaccion;

	public ServicioRevision(RepositorioRevision revision, RepositorioComprobantes comprobantes,
			RepositorioProveedores proveedores, RepositorioIngredientes ingredientes, ServicioCostos costos,
			ServicioStock stock, ServicioRecepcion recepcion, Clock reloj, ApplicationEventPublisher eventos,
			PlatformTransactionManager transacciones) {
		this.revision = revision;
		this.comprobantes = comprobantes;
		this.proveedores = proveedores;
		this.ingredientes = ingredientes;
		this.costos = costos;
		this.stock = stock;
		this.recepcion = recepcion;
		this.reloj = reloj;
		this.eventos = eventos;
		this.transaccion = new TransactionTemplate(transacciones);
	}

	/** {@code elegido}: proveedor recién elegido en la pantalla, para sugerir según sus compras. */
	@Transactional(readOnly = true)
	public Revision ver(NegocioActivo negocio, UUID id, UUID elegido) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		Encabezado e = revision.buscar(n, id).orElseThrow(ServicioRevision::noExiste);
		exigirRevisable(e.estado());
		Optional<Proveedor> proveedor = proveedor(n, elegido == null ? e.proveedorId() : elegido, e.cuitLeido());
		UUID activo = proveedor.filter(Proveedor::activo).map(Proveedor::id).orElse(null);
		List<InsumoVinculable> insumos = revision.insumos(n);
		Sugerencias sugerencias = new Sugerencias(
				insumos.stream().map(i -> new Candidato(i.id(), i.nombre(), i.unidad())).toList(),
				revision.compras(n, activo));
		List<ItemSugerido> items = revision.items(n, id)
			.stream()
			.map(i -> new ItemSugerido(i,
					i.ingredienteId() == null ? sugerencias.para(i.descripcion(), i.unidad()) : null))
			.toList();
		return new Revision(e, activo, proveedor.filter(p -> !p.activo()).orElse(null),
				revision.repetido(n, activo, e.tipo(), normalizar(e.numero())).map(ServicioRevision::dia).orElse(null),
				items, insumos);
	}

	/** Formulario vacío para cargar a mano (CU-11, ID-4); no guarda nada. */
	@Transactional(readOnly = true)
	public Revision nuevo(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		Encabezado vacio = new Encabezado(EstadoComprobante.POR_REVISAR, TipoComprobante.FACTURA, null, null, null,
				null, null, reloj.instant(), null, null, null, List.of(), true, null);
		return new Revision(vacio, null, null, null, List.of(), revision.insumos(negocio.negocioId()));
	}

	/** Crea un borrador sin archivo; acepta datos incompletos (ID-4). */
	@Transactional
	public UUID crear(NegocioActivo negocio, DatosRevision d) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		Validados v = validar(d);
		tomarPedido(negocio, v);
		bloquearRelacionados(n, v);
		UUID id = revision.insertarManual(n, v.datos().tipo());
		revision.guardar(n, id, v.datos(), v.items());
		return id;
	}

	/**
	 * Crea y confirma a la vez: si no se puede confirmar, tampoco queda un borrador (ID-4).
	 * @throws ErrorDeNegocio 409 si ya fue cargado (ID-3.1)
	 */
	public void crearConfirmado(NegocioActivo negocio, DatosRevision d) {
		negocio.exigirRol(Rol.ENCARGADO);
		Validados v = validar(d);
		confirmarTodoONada(negocio, v, () -> revision.insertarManual(negocio.negocioId(), v.datos().tipo()));
	}

	/** Guarda la revisión para seguir después; acepta datos incompletos. */
	@Transactional
	public void guardar(NegocioActivo negocio, UUID id, DatosRevision d) {
		negocio.exigirRol(Rol.ENCARGADO);
		Validados v = validar(d);
		UUID n = negocio.negocioId();
		EstadoComprobante antes = bloquearRevisable(n, id);
		tomarPedido(negocio, v);
		bloquearRelacionados(n, v);
		revision.guardar(n, id, v.datos(), v.items());
		if (antes == EstadoComprobante.CON_ERROR) {
			eventos.publishEvent(new ComprobanteResuelto(n, id));
		}
	}

	/**
	 * Guarda lo que se ve y lo confirma, todo o nada: comprobante, historial y costo de los insumos (solo
	 * facturas), stock y pedido recibido (plan avanzado), y qué insumos vende el proveedor.
	 * @throws ErrorDeNegocio 409 si ya fue cargado (ID-3.1) o si falta decir si la mercadería ya entró
	 */
	public void confirmar(NegocioActivo negocio, UUID id, DatosRevision d) {
		negocio.exigirRol(Rol.ENCARGADO);
		confirmarTodoONada(negocio, validar(d), () -> id);
	}

	private void confirmarTodoONada(NegocioActivo negocio, Validados v, Supplier<UUID> comprobante) {
		try {
			transaccion.executeWithoutResult(estado -> confirmar(negocio, comprobante.get(), v));
		}
		catch (DuplicateKeyException e) {
			// Otra persona confirmó una copia al mismo tiempo.
			throw repetido(negocio.negocioId(), v.datos()).orElseThrow(() -> e);
		}
	}

	private void confirmar(NegocioActivo negocio, UUID id, Validados v) {
		UUID n = negocio.negocioId();
		// Primero el comprobante, después el pedido y sus insumos, para que dos confirmaciones a la vez no se traben.
		bloquearRevisable(n, id);
		Pedido pedido = tomarPedido(negocio, v);
		Map<UUID, Unidad> unidades = bloquearRelacionados(n, v);
		List<ItemRevisado> incluidos = v.items().stream().filter(i -> !i.excluido()).toList();
		exigirCompleto(v.datos(), v.items(), unidades);
		repetido(n, v.datos()).ifPresent(e -> {
			throw e;
		});
		Map<UUID, BigDecimal> cantidades = cantidades(incluidos, unidades);
		boolean yaEntro = negocio.plan() == Plan.AVANZADO && yaEntro(n, v, cantidades.keySet());
		revision.guardar(n, id, v.datos(), v.items());
		revision.confirmar(n, id, negocio.usuarioId());
		eventos.publishEvent(new ComprobanteResuelto(n, id));
		if (v.datos().tipo() == TipoComprobante.FACTURA) {
			costos.registrarCompra(negocio, PreciosDeFactura.calcular(incluidos, unidades), id);
		}
		if (pedido != null) {
			// También si la mercadería ya sumó stock con otro comprobante: el pedido llegó igual.
			recepcion.recibir(negocio, pedido, cantidades);
		}
		if (!yaEntro) {
			stock.registrarCompra(negocio, cantidades, id);
		}
		proveedores.agregarInsumos(n, v.datos().proveedorId(),
				incluidos.stream().map(ItemRevisado::ingredienteId).collect(Collectors.toSet()));
	}

	private Pedido tomarPedido(NegocioActivo negocio, Validados v) {
		UUID pedido = v.datos().pedidoId();
		return pedido == null ? null : recepcion.tomar(negocio, pedido, v.datos().proveedorId());
	}

	/** Lo que entra de cada insumo, en su unidad (IN-4, IN-7). */
	private static Map<UUID, BigDecimal> cantidades(List<ItemRevisado> items, Map<UUID, Unidad> unidades) {
		return items.stream()
			.collect(Collectors.toMap(ItemRevisado::ingredienteId,
					i -> i.unidad().convertir(i.cantidad(), unidades.get(i.ingredienteId())), BigDecimal::add));
	}

	/**
	 * La factura y el remito de una misma compra suman una sola vez. Si hay otro comprobante que puede ser de esta
	 * mercadería, lo decide el usuario.
	 * @throws ErrorDeNegocio 409 si todavía no se le preguntó
	 */
	private boolean yaEntro(UUID negocioId, Validados v, Set<UUID> insumos) {
		List<Parecido> parecidos = revision.parecidos(negocioId, v.datos(), insumos, DIAS_ENTRE_PARECIDOS);
		if (!parecidos.isEmpty() && v.yaEntro() == null) {
			throw new ErrorDeNegocio(409,
					"¿Esta mercadería ya entró con %s?".formatted(parecidos.stream()
						.map(p -> "%s %s del %s".formatted(p.tipo() == TipoComprobante.FACTURA ? "la factura" : "el remito",
								p.numero(), DIA.format(p.fecha())))
						.collect(Collectors.joining(" o "))),
					List.of(YA_ENTRO));
		}
		return !parecidos.isEmpty() && v.yaEntro();
	}

	private EstadoComprobante bloquearRevisable(UUID negocioId, UUID id) {
		EstadoComprobante estado = comprobantes.bloquear(negocioId, id)
			.orElseThrow(ServicioRevision::noExiste)
			.estado();
		exigirRevisable(estado);
		return estado;
	}

	/** Bloquea los insumos, siempre en el mismo orden, y devuelve la unidad de cada uno. */
	private Map<UUID, Unidad> bloquearRelacionados(UUID negocioId, Validados v) {
		if (v.datos().proveedorId() != null
				&& proveedores.buscar(negocioId, v.datos().proveedorId()).filter(Proveedor::activo).isEmpty()) {
			throw noExiste();
		}
		Map<UUID, Unidad> unidades = new HashMap<>();
		v.items()
			.stream()
			.map(ItemRevisado::ingredienteId)
			.filter(Objects::nonNull)
			.distinct()
			.sorted(ORDEN_DE_BLOQUEO)
			.forEach(i -> unidades.put(i, ingredientes.bloquear(negocioId, i)
				.map(Ingrediente::unidad)
				.orElseThrow(ServicioRevision::noExiste)));
		return unidades;
	}

	private Optional<Proveedor> proveedor(UUID negocioId, UUID id, String cuit) {
		if (id != null) {
			return proveedores.buscar(negocioId, id);
		}
		// Puede haberse creado después de la lectura, con otra factura.
		return Cuit.esValido(cuit) ? proveedores.porCuit(negocioId, new Cuit(cuit).valor()) : Optional.empty();
	}

	private Optional<ErrorDeNegocio> repetido(UUID negocioId, DatosGuardados d) {
		return revision.repetido(negocioId, d.proveedorId(), d.tipo(), d.numero())
			.map(cargado -> new ErrorDeNegocio(409,
					"Este comprobante ya fue cargado el " + DIA.format(dia(cargado)), List.of("numero")));
	}

	private void exigirCompleto(DatosGuardados d, List<ItemRevisado> items, Map<UUID, Unidad> unidades) {
		boolean factura = d.tipo() == TipoComprobante.FACTURA;
		exigir(d.proveedorId() != null, FALTA_PROVEEDOR, "proveedor");
		exigir(d.numero() != null, FALTA_NUMERO, "numero");
		exigir(d.fecha() != null && !d.fecha().isBefore(PRIMERA_FECHA)
				&& !d.fecha().isAfter(LocalDate.now(reloj.withZone(ZONA))), FECHA_INVALIDA, "fecha");
		exigir(!factura || positivo(d.total()), FALTA_TOTAL, "total");
		exigir(items.stream().anyMatch(i -> !i.excluido()), SIN_ITEMS, "items");
		exigirItems(items, i -> i.ingredienteId() != null, SIN_VINCULAR);
		exigirItems(items, i -> positivo(i.cantidad()) && i.unidad() != null, FALTA_CANTIDAD);
		exigirItems(items, i -> i.unidad().esCompatible(unidades.get(i.ingredienteId())), OTRA_UNIDAD);
		if (factura) {
			exigirItems(items, i -> positivo(i.subtotal()), FALTA_PRECIO);
		}
	}

	private static void exigir(boolean cumple, String mensaje, String campo) {
		if (!cumple) {
			throw new ErrorDeNegocio(400, mensaje, List.of(campo));
		}
	}

	private static void exigirItems(List<ItemRevisado> items, Predicate<ItemRevisado> cumple, String mensaje) {
		exigir(items.stream().filter(i -> !i.excluido()).allMatch(cumple), mensaje, "items");
	}

	private static boolean positivo(BigDecimal valor) {
		return valor != null && valor.signum() > 0;
	}

	private static void exigirRevisable(EstadoComprobante estado) {
		if (!REVISABLES.contains(estado)) {
			throw new ErrorDeNegocio(409, NO_SE_REVISA);
		}
	}

	private static Validados validar(DatosRevision d) {
		String numero = normalizar(d.numero());
		if (numero != null && numero.length() > 30) {
			throw invalido("numero");
		}
		List<DatosItem> items = d.items() == null ? List.of() : d.items();
		if (items.size() > ITEMS_MAXIMOS || items.stream().anyMatch(Objects::isNull)) {
			throw invalido("items");
		}
		List<String> dudas = d.dudas() == null ? List.of() : d.dudas().stream().filter(CAMPOS::contains).toList();
		return new Validados(
				new DatosGuardados(valor(TipoComprobante.class, d.tipo(), "tipo"), d.proveedorId(), numero, d.fecha(),
						numero(d.total(), Decimales::monto, "total"), dudas, d.pedidoId()),
				items.stream().map(ServicioRevision::validar).toList(), d.yaEntro());
	}

	private static ItemRevisado validar(DatosItem i) {
		String descripcion = i.descripcion() == null ? "" : i.descripcion().strip().replaceAll("\\s+", " ");
		if (descripcion.isEmpty() || descripcion.length() > 200) {
			throw invalido("items");
		}
		BigDecimal cantidad = numero(i.cantidad(), Decimales::cantidad, "items");
		BigDecimal precio = numero(i.precio(), Decimales::monto, "items");
		BigDecimal subtotal = numero(i.subtotal(), Decimales::monto, "items");
		return new ItemRevisado(descripcion, cantidad,
				i.unidad() == null || i.unidad().isEmpty() ? null : valor(Unidad.class, i.unidad(), "items"), precio,
				subtotal, i.dudoso(), i.excluido(), i.ingredienteId());
	}

	private static BigDecimal numero(BigDecimal valor, Function<BigDecimal, Optional<BigDecimal>> ajuste,
			String campo) {
		if (valor == null) {
			return null;
		}
		if (valor.signum() < 0) {
			throw invalido(campo);
		}
		return ajuste.apply(valor).orElseThrow(() -> invalido(campo));
	}

	/** Sin espacios y en mayúsculas, para que un mismo número no pase por distinto. */
	private static String normalizar(String numero) {
		String limpio = numero == null ? "" : numero.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
		return limpio.isEmpty() ? null : limpio;
	}

	private static LocalDate dia(Instant momento) {
		return LocalDate.ofInstant(momento, ZONA);
	}

	private static <E extends Enum<E>> E valor(Class<E> tipo, String texto, String campo) {
		return Arrays.stream(tipo.getEnumConstants())
			.filter(e -> e.name().equals(texto))
			.findFirst()
			.orElseThrow(() -> invalido(campo));
	}

	private static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

	private static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

}
