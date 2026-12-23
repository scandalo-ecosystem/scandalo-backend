package ar.com.scandalo.pp.servicio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;
import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.dominio.EstadoPedido;
import ar.com.scandalo.pp.dominio.FormaPago;
import ar.com.scandalo.pp.dominio.MensajePedido;
import ar.com.scandalo.pp.dominio.Pedido;
import ar.com.scandalo.pp.dominio.Proveedor;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos.ComprobanteDelPedido;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos.DatosGuardados;
import ar.com.scandalo.pp.repositorio.RepositorioPedidos.Resumen;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;

/** Armado, envío y consulta de pedidos a proveedores (CU-14, CU-15, PP-3 a PP-5). */
@Service
public class ServicioPedidos {

	public static final String SIN_INSUMOS = "Elegí al menos un insumo.";

	public static final String CANTIDAD_INVALIDA = "La cantidad tiene que ser mayor que cero.";

	public static final String CANTIDAD_EXCEDIDA = "La cantidad es demasiado grande. Revisala.";

	public static final String ENTREGA_INVALIDA = "Elegí una fecha de entrega desde hoy y dentro del próximo año.";

	public static final String YA_ENVIADO = "Este pedido ya se envió: no se puede cambiar ni eliminar.";

	public static final String CAMBIO = "El pedido cambió mientras tanto. Revisá el mensaje y envialo de nuevo.";

	public static final String FALTA_TELEFONO = "Completá el WhatsApp del proveedor para enviarle el pedido.";

	public static final String FALTA_CORREO = "Completá el correo del proveedor para enviarle el pedido.";

	public static final String CORREO_FALLIDO = "No pudimos enviar el correo. Probá de nuevo o usá WhatsApp.";

	public static final String DEMASIADOS = "Hoy ya se enviaron 20 pedidos por correo. Usá WhatsApp o probá mañana.";

	public static final String NO_SE_REABRE = "Solo se puede reabrir un pedido enviado por WhatsApp.";

	static final int CORREOS_POR_DIA = 20;

	private static final int ULTIMOS = 10;

	private static final int RENGLONES_MAXIMOS = 200;

	private static final int LARGO_OBSERVACIONES = 300;

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	private static final Logger log = LoggerFactory.getLogger(ServicioPedidos.class);

	public record Item(UUID ingredienteId, BigDecimal cantidad) {
	}

	/** El pedido tal como llega de la web, con las cantidades en la unidad de cada insumo. */
	public record DatosPedido(UUID proveedorId, LocalDate entrega, FormaPago pago, String observaciones,
			List<Item> items) {
	}

	/**
	 * Un insumo en la pantalla: {@code cantidad} es la pedida o la sugerida, null si no hay ninguna;
	 * {@code diferencia}, lo recibido menos lo pedido. Lo recibido es null hasta que llega.
	 */
	public record Renglon(UUID id, String nombre, Unidad unidad, BigDecimal stock, BigDecimal minimo,
			boolean elegido, BigDecimal cantidad, BigDecimal precio, BigDecimal subtotal, BigDecimal recibida,
			BigDecimal diferencia) {
	}

	/** Lo que llegó sin estar en el pedido. */
	public record Agregado(UUID id, String nombre, Unidad unidad, BigDecimal cantidad) {
	}

	public record Contacto(UUID id, String razonSocial, String telefono, String email, String observaciones,
			boolean activo) {
	}

	/**
	 * @param proveedor null si el insumo de la alerta no tiene ninguno
	 * @param sinRecibir cuándo se mandó el último pedido que todavía figura sin recibir, o null
	 */
	public record Sugerencia(Contacto proveedor, List<Renglon> insumos, Instant sinRecibir) {
	}

	/** {@code subtotales} por insumo, sin los que no tienen precio; {@code sinPrecio} los cuenta. */
	public record Calculo(Map<UUID, BigDecimal> subtotales, BigDecimal total, int sinPrecio, String mensaje) {
	}

	/**
	 * {@code enlace}, solo si se mandó por WhatsApp y el proveedor sigue teniendo teléfono; {@code comprobante}, el
	 * que lo completó.
	 */
	public record Detalle(UUID id, EstadoPedido estado, CanalEnvio canal, Contacto proveedor, LocalDate entrega,
			FormaPago pago, String observaciones, Instant creado, Instant enviado, Instant recibido,
			BigDecimal total, List<Renglon> insumos, List<Agregado> agregados, ComprobanteDelPedido comprobante,
			String mensaje, String enlace) {
	}

	private record Armado(Proveedor proveedor, DatosGuardados datos) {
	}

	private final RepositorioPedidos pedidos;

	private final RepositorioProveedores proveedores;

	private final RepositorioIngredientes ingredientes;

	private final RepositorioUsuarios usuarios;

	private final Map<CanalEnvio, CanalMensajeria> canales;

	private final Clock reloj;

	public ServicioPedidos(RepositorioPedidos pedidos, RepositorioProveedores proveedores,
			RepositorioIngredientes ingredientes, RepositorioUsuarios usuarios, List<CanalMensajeria> canales,
			Clock reloj) {
		this.pedidos = pedidos;
		this.proveedores = proveedores;
		this.ingredientes = ingredientes;
		this.usuarios = usuarios;
		this.canales = canales.stream().collect(Collectors.toMap(CanalMensajeria::canal, Function.identity()));
		this.reloj = reloj;
	}

	/**
	 * Lo que falta reponer de un proveedor. Desde una alerta llega {@code ingredienteId}, que entra aunque no esté
	 * entre los suyos; sin {@code proveedorId} se busca quién lo vende.
	 */
	@Transactional(readOnly = true)
	public Sugerencia sugerir(NegocioActivo negocio, UUID proveedorId, UUID ingredienteId) {
		exigirEdicion(negocio);
		UUID n = negocio.negocioId();
		if (proveedorId == null && ingredienteId == null) {
			throw invalido("proveedorId");
		}
		UUID elegido = proveedorId == null ? pedidos.proveedorDe(n, ingredienteId).orElse(null) : proveedorId;
		Proveedor proveedor = elegido == null ? null
				: proveedores.buscar(n, elegido).orElseThrow(ServicioPedidos::noExiste);
		Set<UUID> ids = new LinkedHashSet<>();
		if (proveedor != null) {
			ids.addAll(insumosDe(n, proveedor.id()));
		}
		if (ingredienteId != null) {
			ids.add(ingredienteId);
		}
		List<Ingrediente> insumos = ingredientes.buscar(n, ids);
		if (ingredienteId != null && insumos.stream().noneMatch(i -> i.id().equals(ingredienteId))) {
			throw noExiste();
		}
		Instant sinRecibir = proveedor == null ? null
				: pedidos.sinRecibir(n, proveedor.id(), reloj.instant().minus(ServicioRecepcion.ESPERA)).orElse(null);
		return new Sugerencia(contacto(proveedor),
				enOrden(insumos.stream().map(i -> renglon(i, i.cantidadASugerir() != null, i.cantidadASugerir()))),
				sinRecibir);
	}

	/** Subtotales, total y mensaje de lo que está en pantalla, sin guardarlo. */
	@Transactional(readOnly = true)
	public Calculo calcular(NegocioActivo negocio, DatosPedido d) {
		exigirEdicion(negocio);
		Armado a = armar(negocio, d);
		Map<UUID, BigDecimal> subtotales = new LinkedHashMap<>();
		a.datos().renglones().stream().filter(r -> r.precio() != null).forEach(
				r -> subtotales.put(r.ingredienteId(), subtotal(r.cantidad(), r.precio())));
		return new Calculo(subtotales, a.datos().total(), a.datos().renglones().size() - subtotales.size(),
				mensaje(negocio, a.proveedor(), a.datos()));
	}

	@Transactional
	public UUID crear(NegocioActivo negocio, DatosPedido d) {
		exigirEdicion(negocio);
		bloquearInsumos(negocio, d);
		Armado a = armar(negocio, d);
		exigirActivo(a.proveedor());
		return pedidos.insertar(negocio.negocioId(), negocio.usuarioId(), a.datos());
	}

	/** Reemplaza todo el borrador, menos el proveedor. */
	@Transactional
	public void modificar(NegocioActivo negocio, UUID id, DatosPedido d) {
		exigirEdicion(negocio);
		Pedido p = bloquearBorrador(negocio, id);
		if (!p.proveedorId().equals(d.proveedorId())) {
			throw invalido("proveedorId");
		}
		bloquearInsumos(negocio, d);
		pedidos.modificar(negocio.negocioId(), id, armar(negocio, d).datos());
	}

	@Transactional
	public void eliminar(NegocioActivo negocio, UUID id) {
		exigirEdicion(negocio);
		// Los comprobantes van antes que el pedido, como al confirmarlos.
		pedidos.desvincular(negocio.negocioId(), id);
		bloquearBorrador(negocio, id);
		pedidos.eliminar(negocio.negocioId(), id);
	}

	/** También en el plan básico, solo para consulta (SG-8). */
	@Transactional(readOnly = true)
	public Detalle ver(NegocioActivo negocio, UUID id) {
		negocio.exigirRol(Rol.ENCARGADO);
		UUID n = negocio.negocioId();
		Pedido p = pedidos.buscar(n, id).orElseThrow(ServicioPedidos::noExiste);
		Proveedor proveedor = proveedores.buscar(n, p.proveedorId()).orElseThrow();
		Map<UUID, Pedido.Renglon> pedido = p.renglones()
			.stream()
			.collect(Collectors.toMap(Pedido.Renglon::ingredienteId, Function.identity()));
		Set<UUID> ids = new LinkedHashSet<>(pedido.keySet());
		if (p.estado() == EstadoPedido.BORRADOR) {
			ids.addAll(insumosDe(n, p.proveedorId()));
		}
		List<Renglon> insumos = enOrden(ingredientes.buscar(n, ids).stream().map(i -> {
			Pedido.Renglon r = pedido.get(i.id());
			return r == null ? renglon(i, false, i.cantidadASugerir())
					: new Renglon(i.id(), i.nombre(), i.unidad(), i.stock(), i.stockMinimo(), true, r.cantidad(),
							r.precio(), r.precio() == null ? null : subtotal(r.cantidad(), r.precio()), r.recibida(),
							r.recibida() == null ? null : r.recibida().subtract(r.cantidad()));
		}));
		ComprobanteDelPedido comprobante = p.estado() == EstadoPedido.COMPLETADO
				? pedidos.comprobante(n, id).orElse(null) : null;
		String mensaje = mensaje(negocio, proveedor, p);
		String enlace = p.canal() == CanalEnvio.WHATSAPP && proveedor.telefono() != null
				? canales.get(CanalEnvio.WHATSAPP)
					.enviar(new CanalMensajeria.Envio(id, proveedor, null, mensaje, null, null))
				: null;
		return new Detalle(id, p.estado(), p.canal(), contacto(proveedor), p.entrega(), p.pago(), p.observaciones(),
				p.creado(), p.enviado(), p.recibido(), p.total(), insumos,
				comprobante == null ? List.of() : agregados(n, comprobante.id()), comprobante, mensaje, enlace);
	}

	/** Lo que vino sin pedirlo, sumado por insumo y en su unidad (IN-7). */
	private List<Agregado> agregados(UUID negocioId, UUID comprobanteId) {
		Map<UUID, Agregado> todos = new LinkedHashMap<>();
		pedidos.fueraDelPedido(negocioId, comprobanteId)
			.forEach(t -> todos.merge(t.ingredienteId(),
					new Agregado(t.ingredienteId(), t.nombre(), t.unidadInsumo(),
							t.unidad().convertir(t.cantidad(), t.unidadInsumo())),
					(a, b) -> new Agregado(a.id(), a.nombre(), a.unidad(), a.cantidad().add(b.cantidad()))));
		return List.copyOf(todos.values());
	}

	/** Los borradores y los últimos pedidos a un proveedor, en cualquier plan. */
	@Transactional(readOnly = true)
	public List<Resumen> ultimos(NegocioActivo negocio, UUID proveedorId) {
		negocio.exigirRol(Rol.ENCARGADO);
		proveedores.buscar(negocio.negocioId(), proveedorId).orElseThrow(ServicioPedidos::noExiste);
		return pedidos.ultimos(negocio.negocioId(), proveedorId, ULTIMOS);
	}

	/**
	 * Manda un borrador guardado. Queda Enviado solo si el correo salió o si ya está el enlace de WhatsApp.
	 * @param visto el mensaje que tenía en pantalla quien lo envía
	 * @return el enlace de WhatsApp, o null si salió por correo
	 * @throws ErrorDeNegocio 409 falta el contacto, cambió el mensaje o ya se envió; 429 tope de correos; 502 falló
	 * el correo
	 */
	@Transactional
	public String enviar(NegocioActivo negocio, UUID id, CanalEnvio canal, String visto) {
		exigirEdicion(negocio);
		if (canal == null) {
			throw invalido("canal");
		}
		UUID n = negocio.negocioId();
		// Con el pedido tomado, el mismo envío repetido espera y encuentra que ya salió.
		Pedido p = bloquearBorrador(negocio, id);
		Proveedor proveedor = proveedores.buscar(n, p.proveedorId()).orElseThrow();
		exigirActivo(proveedor);
		CanalMensajeria medio = canales.get(canal);
		if (medio.contacto(proveedor) == null) {
			throw canal == CanalEnvio.WHATSAPP ? new ErrorDeNegocio(409, FALTA_TELEFONO, List.of("telefono"))
					: new ErrorDeNegocio(409, FALTA_CORREO, List.of("email"));
		}
		exigirEntrega(p.entrega());
		String mensaje = mensaje(negocio, proveedor, p);
		if (!mensaje.equals(visto)) {
			throw new ErrorDeNegocio(409, CAMBIO, List.of("mensaje"));
		}
		if (canal == CanalEnvio.EMAIL
				&& pedidos.porCorreoDesde(n, hoy().atStartOfDay(ZONA).toInstant()) >= CORREOS_POR_DIA) {
			throw new ErrorDeNegocio(429, DEMASIADOS);
		}
		Usuario quien = usuarios.buscar(negocio.usuarioId()).orElseThrow();
		try {
			String enlace = medio.enviar(new CanalMensajeria.Envio(id, proveedor, pedidos.negocio(n), mensaje,
					quien.nombre(), quien.email()));
			pedidos.marcar(n, id, canal, reloj.instant());
			return enlace;
		}
		catch (CorreoNoEnviado e) {
			log.warn("Pedido {}: {}", id, e.getMessage());
			throw new ErrorDeNegocio(502, CORREO_FALLIDO);
		}
	}

	/** «No lo mandé»: el sistema no sabe si el mensaje salió de WhatsApp, así que lo dice el usuario. */
	@Transactional
	public void reabrir(NegocioActivo negocio, UUID id) {
		exigirEdicion(negocio);
		Pedido p = bloquear(negocio, id);
		if (p.estado() != EstadoPedido.ENVIADO || p.canal() != CanalEnvio.WHATSAPP) {
			throw new ErrorDeNegocio(409, NO_SE_REABRE);
		}
		pedidos.marcar(negocio.negocioId(), id, null, null);
	}

	private static void exigirEdicion(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		negocio.exigirPlanAvanzado();
	}

	private static void exigirActivo(Proveedor p) {
		if (!p.activo()) {
			throw new ErrorDeNegocio(409, "«" + p.razonSocial() + "» está inactivo. Activalo para hacerle un pedido.");
		}
	}

	private void exigirEntrega(LocalDate entrega) {
		LocalDate hoy = hoy();
		if (entrega != null && (entrega.isBefore(hoy) || entrega.isAfter(hoy.plusYears(1)))) {
			throw new ErrorDeNegocio(400, ENTREGA_INVALIDA, List.of("entrega"));
		}
	}

	private Pedido bloquear(NegocioActivo negocio, UUID id) {
		return pedidos.bloquear(negocio.negocioId(), id).orElseThrow(ServicioPedidos::noExiste);
	}

	private Pedido bloquearBorrador(NegocioActivo negocio, UUID id) {
		Pedido p = bloquear(negocio, id);
		if (p.estado() != EstadoPedido.BORRADOR) {
			throw new ErrorDeNegocio(409, YA_ENVIADO);
		}
		return p;
	}

	/** Para que nadie les cambie la unidad ni los elimine mientras entran al pedido. */
	private void bloquearInsumos(NegocioActivo negocio, DatosPedido d) {
		ingredientes.bloquear(negocio.negocioId(), validar(d.items()).keySet());
	}

	private Armado armar(NegocioActivo negocio, DatosPedido d) {
		UUID n = negocio.negocioId();
		if (d.proveedorId() == null) {
			throw invalido("proveedorId");
		}
		Map<UUID, BigDecimal> cantidades = validar(d.items());
		exigirEntrega(d.entrega());
		String observaciones = d.observaciones() == null ? "" : d.observaciones().strip().replaceAll("\\s+", " ");
		if (observaciones.length() > LARGO_OBSERVACIONES) {
			throw invalido("observaciones");
		}
		Proveedor proveedor = proveedores.buscar(n, d.proveedorId()).orElseThrow(ServicioPedidos::noExiste);
		List<Ingrediente> insumos = ingredientes.buscar(n, cantidades.keySet());
		if (insumos.size() != cantidades.size()) {
			throw noExiste();
		}
		List<Pedido.Renglon> renglones = insumos.stream()
			.sorted(Comparator.comparing((Ingrediente i) -> i.nombre().toLowerCase()).thenComparing(i -> i.id().toString()))
			.map(i -> new Pedido.Renglon(i.id(), i.nombre(), i.unidad(), cantidades.get(i.id()), i.precio(), null))
			.toList();
		BigDecimal total = BigDecimal.ZERO;
		for (Pedido.Renglon r : renglones) {
			if (r.precio() != null) {
				total = Decimales.monto(total.add(subtotal(r.cantidad(), r.precio())))
					.orElseThrow(() -> new ErrorDeNegocio(400, CANTIDAD_EXCEDIDA, List.of(r.ingredienteId().toString())));
			}
		}
		return new Armado(proveedor, new DatosGuardados(proveedor.id(), d.entrega(), d.pago(),
				observaciones.isEmpty() ? null : observaciones, total, renglones));
	}

	private static Map<UUID, BigDecimal> validar(List<Item> items) {
		if (items == null || items.isEmpty()) {
			throw new ErrorDeNegocio(400, SIN_INSUMOS, List.of("items"));
		}
		if (items.size() > RENGLONES_MAXIMOS) {
			throw invalido("items");
		}
		Map<UUID, BigDecimal> cantidades = new LinkedHashMap<>();
		List<String> malas = new ArrayList<>();
		for (Item i : items) {
			if (i == null || i.ingredienteId() == null) {
				throw invalido("items");
			}
			BigDecimal cantidad = i.cantidad() == null ? BigDecimal.ZERO
					: Decimales.cantidad(i.cantidad())
						.orElseThrow(() -> new ErrorDeNegocio(400, CANTIDAD_EXCEDIDA,
								List.of(i.ingredienteId().toString())));
			if (cantidad.signum() <= 0) {
				malas.add(i.ingredienteId().toString());
			}
			if (cantidades.put(i.ingredienteId(), cantidad) != null) {
				throw invalido("items");
			}
		}
		if (!malas.isEmpty()) {
			throw new ErrorDeNegocio(400, CANTIDAD_INVALIDA, malas);
		}
		return cantidades;
	}

	private List<UUID> insumosDe(UUID negocioId, UUID proveedorId) {
		return proveedores.insumos(negocioId, proveedorId)
			.stream()
			.map(RepositorioProveedores.InsumoProvisto::id)
			.toList();
	}

	private String mensaje(NegocioActivo negocio, Proveedor proveedor, DatosGuardados d) {
		return MensajePedido.de(proveedor.razonSocial(), pedidos.negocio(negocio.negocioId()), d.renglones(),
				d.entrega(), d.pago(), d.observaciones());
	}

	private String mensaje(NegocioActivo negocio, Proveedor proveedor, Pedido p) {
		return MensajePedido.de(proveedor.razonSocial(), pedidos.negocio(negocio.negocioId()), p.renglones(),
				p.entrega(), p.pago(), p.observaciones());
	}

	private static Renglon renglon(Ingrediente i, boolean elegido, BigDecimal cantidad) {
		return new Renglon(i.id(), i.nombre(), i.unidad(), i.stock(), i.stockMinimo(), elegido, cantidad, i.precio(),
				cantidad == null || i.precio() == null ? null : subtotal(cantidad, i.precio()), null, null);
	}

	private static BigDecimal subtotal(BigDecimal cantidad, BigDecimal precio) {
		return cantidad.multiply(precio).setScale(2, RoundingMode.HALF_UP);
	}

	/** Primero los elegidos. */
	private static List<Renglon> enOrden(Stream<Renglon> renglones) {
		return renglones
			.sorted(Comparator.comparing((Renglon r) -> !r.elegido())
				.thenComparing(r -> r.nombre().toLowerCase())
				.thenComparing(r -> r.id().toString()))
			.toList();
	}

	private static Contacto contacto(Proveedor p) {
		return p == null ? null
				: new Contacto(p.id(), p.razonSocial(), p.telefono(), p.email(), p.observaciones(), p.activo());
	}

	private LocalDate hoy() {
		return LocalDate.now(reloj.withZone(ZONA));
	}

	private static ErrorDeNegocio noExiste() {
		return new ErrorDeNegocio(404, "No existe.");
	}

	private static ErrorDeNegocio invalido(String campo) {
		return new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of(campo));
	}

}
