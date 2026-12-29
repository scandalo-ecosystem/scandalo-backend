package ar.com.scandalo.in.servicio;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.MovimientoStock;
import ar.com.scandalo.in.dominio.StockCambiado;
import ar.com.scandalo.in.dominio.StockDeCompra;
import ar.com.scandalo.in.dominio.TipoMovimiento;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.Comprado;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.Vigente;
import ar.com.scandalo.in.repositorio.RepositorioStock;
import ar.com.scandalo.in.repositorio.RepositorioStock.Origen;
import ar.com.scandalo.in.repositorio.RepositorioStock.Salida;

/**
 * Stock vigente: todo cambio pasa por acá, deja su movimiento (IN-4, RNF-12) y se avisa con
 * {@link StockCambiado} (AN-1).
 */
@Service
public class ServicioStock {

	public static final String INICIAL = "Stock inicial";

	public static final String INICIAL_INVALIDO = "El stock tiene que ser mayor que cero. Si no hay, dejalo vacío.";

	public static final String CON_MOVIMIENTOS = "Este insumo ya tiene movimientos de stock.";

	public static final String STOCK_EXCEDIDO = "La cantidad es demasiado grande. Revisala.";

	public static final String RECUENTO = "Recuento físico";

	public static final String CANTIDAD_INVALIDA = "La cantidad tiene que ser mayor que cero.";

	public static final String CANTIDAD_NEGATIVA = "La cantidad no puede ser negativa.";

	public static final String FALTA_MOTIVO = "Escribí el motivo.";

	public static final String SIN_REGISTRAR = "Todavía no sabemos cuánto hay de este insumo. Primero hacé un recuento.";

	public static final String CAMBIO_EL_STOCK = "El stock cambió mientras tanto. Revisá la cantidad y guardá de nuevo.";

	static final int POR_PAGINA = 10;

	private static final int LARGO_MOTIVO = 120;

	public enum TipoAjuste {

		MERMA, RECUENTO

	}

	/**
	 * Lo que se perdió o lo que se contó, en una unidad compatible con la del insumo. {@code stockVisto} es el que
	 * tenía en pantalla quien lo carga, null si estaba sin registrar.
	 */
	public record Ajuste(UUID ingredienteId, TipoAjuste tipo, BigDecimal cantidad, Unidad unidad, String motivo,
			BigDecimal stockVisto) {
	}

	/** {@code cambio} es 0 si lo contado coincide con el stock. */
	public record Ajustado(BigDecimal stock, BigDecimal cambio) {
	}

	/** Lo que usó una venta de un insumo, en su unidad; negativo si se corrige y vuelve. */
	public record SalidaPorVenta(UUID ventaId, UUID ingredienteId, BigDecimal cantidad) {
	}

	/** Nombres de los insumos que quedaron en negativo y de los que no se descontaron por estar sin registrar. */
	public record TrasLasVentas(List<String> enNegativo, List<String> sinRegistrar) {
	}

	public record Consulta(Ingrediente insumo, List<MovimientoStock> movimientos, int total) {
	}

	private final RepositorioStock stock;

	private final RepositorioIngredientes ingredientes;

	private final ApplicationEventPublisher eventos;

	public ServicioStock(RepositorioStock stock, RepositorioIngredientes ingredientes,
			ApplicationEventPublisher eventos) {
		this.stock = stock;
		this.ingredientes = ingredientes;
		this.eventos = eventos;
	}

	/** Movimientos de un insumo para cualquier rol y plan; el Cocinero no ve de qué compra o venta salieron (CP-11). */
	@Transactional(readOnly = true)
	public Consulta ver(NegocioActivo negocio, UUID id, int pagina) {
		if (pagina < 1) {
			throw ServicioIngredientes.invalido("pagina");
		}
		UUID n = negocio.negocioId();
		Ingrediente insumo = ingredientes.buscar(n, List.of(id))
			.stream()
			.findFirst()
			.orElseThrow(ServicioIngredientes::noExiste);
		List<MovimientoStock> movimientos = stock.movimientos(n, id, POR_PAGINA, (pagina - 1L) * POR_PAGINA);
		return new Consulta(insumo,
				negocio.rol().alcanza(Rol.ENCARGADO) ? movimientos
						: movimientos.stream().map(MovimientoStock::sinOrigen).toList(),
				stock.contar(n, id));
	}

	/** Con el plan básico el stock queda viejo: se consulta, pero no se avisa. */
	public static boolean bajo(NegocioActivo negocio, Ingrediente insumo) {
		return negocio.plan() == Plan.AVANZADO && estado(insumo).bajo();
	}

	/** Si la lista de insumos lleva la columna de stock. */
	public boolean seMuestra(NegocioActivo negocio) {
		return negocio.plan() == Plan.AVANZADO || stock.hayMovimientos(negocio.negocioId());
	}

	/**
	 * Lo que ya había de un insumo, que está bloqueado.
	 * @throws ErrorDeNegocio 409 si ya tiene movimientos
	 */
	@Transactional
	public void cargarInicial(NegocioActivo negocio, UUID id, BigDecimal cantidad) {
		negocio.exigirRol(Rol.ENCARGADO);
		negocio.exigirPlanAvanzado();
		if (cantidad.signum() <= 0) {
			throw new ErrorDeNegocio(400, INICIAL_INVALIDO, List.of("stockActual"));
		}
		BigDecimal ajustada = Decimales.cantidad(cantidad)
			.orElseThrow(() -> new ErrorDeNegocio(400, STOCK_EXCEDIDO, List.of("stockActual")));
		if (ajustada.signum() == 0) {
			throw new ErrorDeNegocio(400, INICIAL_INVALIDO, List.of("stockActual"));
		}
		if (stock.contar(negocio.negocioId(), id) > 0) {
			throw new ErrorDeNegocio(409, CON_MOVIMIENTOS, List.of("stockActual"));
		}
		mover(negocio, Map.of(id, ajustada),
				new Origen(TipoMovimiento.AJUSTE_RECUENTO, null, INICIAL, negocio.usuarioId()));
	}

	/**
	 * Merma o recuento de un insumo, para cualquier rol del plan avanzado (CU-20, IN-6).
	 * @throws ErrorDeNegocio 409 si el stock no es el que vio el usuario, con el vigente en los detalles: puede
	 * haber entrado una compra o ser el mismo pedido repetido
	 */
	@Transactional
	public Ajustado ajustar(NegocioActivo negocio, Ajuste a) {
		negocio.exigirPlanAvanzado();
		if (a.ingredienteId() == null) {
			throw ServicioIngredientes.invalido("ingredienteId");
		}
		if (a.tipo() == null) {
			throw ServicioIngredientes.invalido("tipo");
		}
		String motivo = a.motivo() == null ? "" : a.motivo().strip().replaceAll("\\s+", " ");
		if (motivo.length() > LARGO_MOTIVO) {
			throw ServicioIngredientes.invalido("motivo");
		}
		UUID n = negocio.negocioId();
		ingredientes.bloquear(n, a.ingredienteId()).orElseThrow(ServicioIngredientes::noExiste);
		// Se lee después de bloquearlo: así el stock es el último.
		Ingrediente insumo = ingredientes.buscar(n, List.of(a.ingredienteId())).getFirst();
		BigDecimal cantidad = enSuUnidad(a, insumo);
		if (!mismoStock(a.stockVisto(), insumo.stock())) {
			throw new ErrorDeNegocio(409, CAMBIO_EL_STOCK, insumo.stock() == null ? List.of("stockVisto")
					: List.of("stockVisto", insumo.stock().toPlainString()));
		}
		return a.tipo() == TipoAjuste.MERMA ? registrarMerma(negocio, insumo, cantidad, motivo)
				: registrarRecuento(negocio, insumo, cantidad, motivo);
	}

	private Ajustado registrarMerma(NegocioActivo negocio, Ingrediente insumo, BigDecimal cantidad, String motivo) {
		if (insumo.stock() == null) {
			throw new ErrorDeNegocio(409, SIN_REGISTRAR);
		}
		if (cantidad.signum() == 0) {
			throw new ErrorDeNegocio(400, CANTIDAD_INVALIDA, List.of("cantidad"));
		}
		if (motivo.isEmpty()) {
			throw new ErrorDeNegocio(400, FALTA_MOTIVO, List.of("motivo"));
		}
		return dejarEn(negocio, insumo, insumo.stock().subtract(cantidad), TipoMovimiento.AJUSTE_MERMA, motivo);
	}

	private Ajustado registrarRecuento(NegocioActivo negocio, Ingrediente insumo, BigDecimal contado,
			String motivo) {
		if (insumo.stock() == null) {
			// Un movimiento no puede ser de 0: sin nada, sigue sin registrar.
			if (contado.signum() == 0) {
				throw new ErrorDeNegocio(400, CANTIDAD_INVALIDA, List.of("cantidad"));
			}
			return dejarEn(negocio, insumo, contado, TipoMovimiento.AJUSTE_RECUENTO, INICIAL);
		}
		return dejarEn(negocio, insumo, contado, TipoMovimiento.AJUSTE_RECUENTO, motivo.isEmpty() ? RECUENTO : motivo);
	}

	private Ajustado dejarEn(NegocioActivo negocio, Ingrediente insumo, BigDecimal nuevo, TipoMovimiento tipo,
			String motivo) {
		BigDecimal cambio = insumo.stock() == null ? nuevo : nuevo.subtract(insumo.stock());
		if (Decimales.cantidad(nuevo).isEmpty() || Decimales.cantidad(cambio).isEmpty()) {
			throw new ErrorDeNegocio(400, STOCK_EXCEDIDO, List.of("cantidad"));
		}
		mover(negocio, Map.of(insumo.id(), cambio), new Origen(tipo, null, motivo, negocio.usuarioId()));
		return new Ajustado(nuevo, cambio);
	}

	private static BigDecimal enSuUnidad(Ajuste a, Ingrediente insumo) {
		if (a.unidad() == null || !a.unidad().esCompatible(insumo.unidad())) {
			throw ServicioIngredientes.invalido("unidad");
		}
		if (a.cantidad() == null) {
			throw ServicioIngredientes.invalido("cantidad");
		}
		if (a.cantidad().signum() < 0) {
			throw new ErrorDeNegocio(400, CANTIDAD_NEGATIVA, List.of("cantidad"));
		}
		return Decimales.cantidad(a.unidad().convertir(a.cantidad(), insumo.unidad()))
			.orElseThrow(() -> new ErrorDeNegocio(400, STOCK_EXCEDIDO, List.of("cantidad")));
	}

	private static boolean mismoStock(BigDecimal visto, BigDecimal vigente) {
		return visto == null || vigente == null ? visto == vigente : visto.compareTo(vigente) == 0;
	}

	/**
	 * Entrada de un comprobante que se está confirmando, por insumo y en su unidad. {@code insumos}: lo que tenían al
	 * bloquearlos. Con el plan básico no hace nada.
	 */
	@Transactional
	public void registrarCompra(NegocioActivo negocio, List<Vigente> insumos, Map<UUID, BigDecimal> cantidades,
			UUID comprobanteId) {
		if (negocio.plan() == Plan.AVANZADO) {
			mover(negocio, insumos.stream().collect(Collectors.toMap(Vigente::id, Vigente::stock)), cantidades,
					new Origen(TipoMovimiento.ENTRADA_COMPRA, comprobanteId, null, negocio.usuarioId()));
		}
	}

	/** Lo que sumó cada insumo de un comprobante (ID-5). */
	public List<StockDeCompra> entradasDe(UUID negocioId, UUID comprobanteId) {
		return stock.entradas(negocioId, comprobanteId);
	}

	/**
	 * Descuenta lo que sumó un comprobante que se está anulando, en cualquier plan (ID-5). {@code compra}: sus
	 * insumos, ya bloqueados. Puede dejar el stock en negativo.
	 */
	@Transactional
	public void anularCompra(NegocioActivo negocio, List<Comprado> compra, UUID comprobanteId) {
		List<Comprado> entraron = compra.stream().filter(c -> c.sumado() != null).toList();
		mover(negocio, entraron.stream().collect(Collectors.toMap(c -> c.insumo().id(), c -> c.insumo().stock())),
				entraron.stream().collect(Collectors.toMap(c -> c.insumo().id(), c -> c.sumado().negate())),
				new Origen(TipoMovimiento.REVERSION_COMPRA, comprobanteId, null, negocio.usuarioId()));
	}

	/** Antes de {@link #registrarVentas}: nadie más les cambia el stock hasta el final de la transacción. */
	@Transactional
	public void bloquear(NegocioActivo negocio, Collection<UUID> insumos) {
		ingredientes.bloquear(negocio.negocioId(), insumos);
	}

	/**
	 * Descuenta las ventas de insumos ya bloqueados, con un movimiento por venta e insumo (IN-5). Los que están sin
	 * registrar no se tocan: arrancarían en negativo sin saber cuánto había.
	 */
	@Transactional
	public TrasLasVentas registrarVentas(NegocioActivo negocio, List<SalidaPorVenta> salidas) {
		UUID n = negocio.negocioId();
		Set<UUID> ids = salidas.stream()
			.filter(s -> s.cantidad().signum() != 0)
			.map(SalidaPorVenta::ingredienteId)
			.collect(Collectors.toSet());
		Map<UUID, BigDecimal> queda = new HashMap<>();
		List<String> sinRegistrar = new ArrayList<>();
		for (Ingrediente i : enOrden(ingredientes.buscar(n, ids))) {
			if (i.stock() == null) {
				sinRegistrar.add(i.nombre());
			}
			else {
				queda.put(i.id(), i.stock());
			}
		}
		List<SalidaPorVenta> validas = salidas.stream()
			.filter(s -> s.cantidad().signum() != 0 && queda.containsKey(s.ingredienteId()))
			.toList();
		for (SalidaPorVenta s : validas) {
			entra(s.cantidad(), "platos");
			queda.merge(s.ingredienteId(), s.cantidad(), (hay, usa) -> entra(hay.subtract(usa), "platos"));
		}
		if (validas.isEmpty()) {
			return new TrasLasVentas(List.of(), sinRegistrar);
		}
		stock.vender(n, validas.stream().map(s -> new Salida(s.ventaId(), s.ingredienteId(), s.cantidad())).toList(),
				negocio.usuarioId());
		List<Ingrediente> movidos = enOrden(ingredientes.buscar(n, queda.keySet()));
		avisar(negocio, movidos.stream().map(ServicioStock::estado).toList());
		return new TrasLasVentas(
				movidos.stream().filter(i -> i.stock().signum() < 0).map(Ingrediente::nombre).toList(), sinRegistrar);
	}

	private static List<Ingrediente> enOrden(List<Ingrediente> insumos) {
		return insumos.stream().sorted(Comparator.comparing(Ingrediente::nombre, String.CASE_INSENSITIVE_ORDER)).toList();
	}

	/** Vuelve a mirar si falta el insumo, sin mover el stock: cambió su mínimo. */
	@Transactional
	public void revisarMinimo(NegocioActivo negocio, UUID id) {
		avisar(negocio,
				ingredientes.buscar(negocio.negocioId(), List.of(id)).stream().map(ServicioStock::estado).toList());
	}

	private void mover(NegocioActivo negocio, Map<UUID, BigDecimal> cantidades, Origen origen) {
		mover(negocio, ingredientes.bloquear(negocio.negocioId(), cantidades.keySet())
			.stream()
			.collect(Collectors.toMap(Vigente::id, Vigente::stock)), cantidades, origen);
	}

	/** {@code hay}: el stock de cada insumo, que ya está bloqueado. */
	private void mover(NegocioActivo negocio, Map<UUID, BigDecimal> hay, Map<UUID, BigDecimal> cantidades,
			Origen origen) {
		// Lo que se redondea a cero no es un movimiento.
		Map<UUID, BigDecimal> ajustadas = cantidades.entrySet()
			.stream()
			.map(e -> Map.entry(e.getKey(), entra(e.getValue())))
			.filter(e -> e.getValue().signum() != 0)
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		if (ajustadas.isEmpty()) {
			return;
		}
		ajustadas.forEach((id, cantidad) -> entra(hay.get(id).add(cantidad)));
		avisar(negocio, stock.mover(negocio.negocioId(), ajustadas, origen));
	}

	private void avisar(NegocioActivo negocio, List<StockCambiado.Estado> insumos) {
		if (negocio.plan() == Plan.AVANZADO) {
			eventos.publishEvent(new StockCambiado(negocio.negocioId(), insumos));
		}
	}

	private static StockCambiado.Estado estado(Ingrediente i) {
		return new StockCambiado.Estado(i.id(), i.nombre(), i.unidad(), i.stock(), i.stockMinimo());
	}

	/** Con 3 decimales, si entra en la columna. */
	private static BigDecimal entra(BigDecimal cantidad) {
		return entra(cantidad, "items");
	}

	private static BigDecimal entra(BigDecimal cantidad, String campo) {
		return Decimales.cantidad(cantidad)
			.orElseThrow(() -> new ErrorDeNegocio(400, STOCK_EXCEDIDO, List.of(campo)));
	}

}
