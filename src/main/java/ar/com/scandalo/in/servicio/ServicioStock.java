package ar.com.scandalo.in.servicio;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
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
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.repositorio.RepositorioStock;
import ar.com.scandalo.in.repositorio.RepositorioStock.Origen;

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

	static final int POR_PAGINA = 10;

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

	/** Movimientos de un insumo para cualquier rol y plan; el Cocinero no ve de qué compra salieron (CP-11). */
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
						: movimientos.stream().map(MovimientoStock::sinComprobante).toList(),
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
	 * Entrada de un comprobante que se está confirmando, por insumo y en su unidad. Los insumos ya están
	 * bloqueados. Con el plan básico no hace nada.
	 */
	@Transactional
	public void registrarCompra(NegocioActivo negocio, Map<UUID, BigDecimal> cantidades, UUID comprobanteId) {
		if (negocio.plan() == Plan.AVANZADO) {
			mover(negocio, cantidades,
					new Origen(TipoMovimiento.ENTRADA_COMPRA, comprobanteId, null, negocio.usuarioId()));
		}
	}

	/** Lo que sumó cada insumo de un comprobante (ID-5). */
	public List<StockDeCompra> entradasDe(UUID negocioId, UUID comprobanteId) {
		return stock.entradas(negocioId, comprobanteId);
	}

	/**
	 * Descuenta lo que sumó un comprobante que se está anulando, en cualquier plan (ID-5). Los insumos ya están
	 * bloqueados. Puede dejar el stock en negativo.
	 */
	@Transactional
	public void anularCompra(NegocioActivo negocio, UUID comprobanteId) {
		mover(negocio,
				stock.entradas(negocio.negocioId(), comprobanteId)
					.stream()
					.collect(Collectors.toMap(StockDeCompra::ingredienteId, e -> e.sumado().negate())),
				new Origen(TipoMovimiento.REVERSION_COMPRA, comprobanteId, null, negocio.usuarioId()));
	}

	/** Vuelve a mirar si falta el insumo, sin mover el stock: cambió su mínimo. */
	@Transactional
	public void revisarMinimo(NegocioActivo negocio, UUID id) {
		avisar(negocio, ingredientes.buscar(negocio.negocioId(), List.of(id)));
	}

	private void mover(NegocioActivo negocio, Map<UUID, BigDecimal> cantidades, Origen origen) {
		UUID n = negocio.negocioId();
		// Lo que se redondea a cero no es un movimiento.
		Map<UUID, BigDecimal> ajustadas = cantidades.entrySet()
			.stream()
			.map(e -> Map.entry(e.getKey(), entra(e.getValue())))
			.filter(e -> e.getValue().signum() != 0)
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		if (ajustadas.isEmpty()) {
			return;
		}
		ingredientes.buscar(n, ajustadas.keySet())
			.stream()
			.filter(i -> i.stock() != null)
			.forEach(i -> entra(i.stock().add(ajustadas.get(i.id()))));
		stock.mover(n, ajustadas, origen);
		avisar(negocio, ingredientes.buscar(n, ajustadas.keySet()));
	}

	private void avisar(NegocioActivo negocio, List<Ingrediente> insumos) {
		if (negocio.plan() == Plan.AVANZADO) {
			eventos.publishEvent(new StockCambiado(negocio.negocioId(),
					insumos.stream().map(i -> estado(i)).toList()));
		}
	}

	private static StockCambiado.Estado estado(Ingrediente i) {
		return new StockCambiado.Estado(i.id(), i.nombre(), i.unidad(), i.stock(), i.stockMinimo());
	}

	/** Con 3 decimales, si entra en la columna. */
	private static BigDecimal entra(BigDecimal cantidad) {
		return Decimales.cantidad(cantidad)
			.orElseThrow(() -> new ErrorDeNegocio(400, STOCK_EXCEDIDO, List.of("items")));
	}

}
