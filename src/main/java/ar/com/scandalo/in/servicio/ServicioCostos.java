package ar.com.scandalo.in.servicio;

import static ar.com.scandalo.in.repositorio.RepositorioIngredientes.ORDEN_DE_BLOQUEO;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.CostosCambiados;
import ar.com.scandalo.in.dominio.CostosCambiados.Cambio;
import ar.com.scandalo.in.dominio.CostosCambiados.Motivo;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.PrecioDeCompra;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;

/**
 * Costo unitario vigente: todo cambio pasa por acá, queda en el historial (IN-2, RNF-12) y se avisa con
 * {@link CostosCambiados} (PC-4).
 */
@Service
public class ServicioCostos {

	public static final String PRECIO_INVALIDO = "El precio tiene que ser mayor que cero.";

	/** Precio nuevo de un insumo, tal como llega de la web. */
	public record CambioDePrecio(UUID id, BigDecimal precio) {
	}

	private final RepositorioIngredientes ingredientes;

	private final ApplicationEventPublisher eventos;

	public ServicioCostos(RepositorioIngredientes ingredientes, ApplicationEventPublisher eventos) {
		this.ingredientes = ingredientes;
		this.eventos = eventos;
	}

	/** Ajuste manual de uno o varios precios: se guardan todos o ninguno (IN-2). */
	@Transactional
	public void ajustar(NegocioActivo negocio, List<CambioDePrecio> cambios) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (cambios.stream().anyMatch(c -> c == null || c.id() == null)) {
			throw ServicioIngredientes.invalido("id");
		}
		// Siempre en el mismo orden, para que dos ajustes a la vez no se bloqueen entre sí.
		List<CambioDePrecio> validos = cambios.stream()
			.map(c -> new CambioDePrecio(c.id(), validar(c.precio())))
			.sorted(Comparator.comparing(CambioDePrecio::id, ORDEN_DE_BLOQUEO))
			.toList();
		avisar(negocio.negocioId(), Motivo.AJUSTE, null,
				validos.stream()
					.flatMap(c -> cambiar(negocio.negocioId(), c.id(), c.precio(), negocio.usuarioId()).stream())
					.toList());
	}

	/**
	 * Ajuste manual: cambia el costo vigente y lo agrega al historial. Con el mismo precio no hace nada. El precio ya
	 * viene validado.
	 * @throws ErrorDeNegocio 404 el insumo no existe en este negocio
	 */
	@Transactional
	public void actualizar(UUID negocioId, UUID ingredienteId, BigDecimal precio, UUID usuarioId) {
		avisar(negocioId, Motivo.AJUSTE, null,
				cambiar(negocioId, ingredienteId, precio, usuarioId).stream().toList());
	}

	/** Vacío si ya tenía ese precio. */
	private Optional<Cambio> cambiar(UUID negocioId, UUID ingredienteId, BigDecimal precio, UUID usuarioId) {
		Ingrediente actual = ingredientes.bloquear(negocioId, ingredienteId)
			.orElseThrow(ServicioIngredientes::noExiste);
		if (mismo(actual.precio(), precio)) {
			return Optional.empty();
		}
		ingredientes.registrarPrecio(negocioId, ingredienteId, precio, OrigenPrecio.AJUSTE_MANUAL, usuarioId, null);
		return Optional.of(cambio(actual, precio));
	}

	/**
	 * Precios de una factura que se está confirmando, por insumo (IN-2). Quedan en el historial aunque no
	 * cambien, porque ahí se ve cada compra (IN-3). Los insumos ya están bloqueados.
	 */
	@Transactional
	public void registrarCompra(NegocioActivo negocio, Map<UUID, BigDecimal> precios, UUID comprobanteId) {
		UUID n = negocio.negocioId();
		List<Cambio> cambian = ingredientes.buscar(n, precios.keySet())
			.stream()
			.filter(i -> !mismo(i.precio(), validar(precios.get(i.id()))))
			.map(i -> cambio(i, validar(precios.get(i.id()))))
			.toList();
		precios.forEach((insumo, precio) -> ingredientes.registrarPrecio(n, insumo, validar(precio),
				OrigenPrecio.FACTURA, negocio.usuarioId(), comprobanteId));
		avisar(n, Motivo.FACTURA, comprobanteId, cambian);
	}

	/** Precios que dejó un comprobante y a cuál volvería cada insumo si se anula (ID-5). */
	public List<PrecioDeCompra> preciosDe(UUID negocioId, UUID comprobanteId) {
		return ingredientes.preciosDe(negocioId, comprobanteId);
	}

	/**
	 * Anula los precios de un comprobante, que ya está bloqueado: cada insumo cuyo costo vigente salió de él vuelve
	 * al anterior (ID-5). Deja bloqueados todos los insumos del comprobante.
	 */
	@Transactional
	public void anularCompra(UUID negocioId, UUID comprobanteId) {
		// Primero se bloquean, siempre en el mismo orden; recién después se mira a qué precio vuelven.
		// Van también los que solo sumaron stock, que se descuenta después.
		ingredientes.insumosDe(negocioId, comprobanteId)
			.stream()
			.sorted(ORDEN_DE_BLOQUEO)
			.forEach(i -> ingredientes.bloquear(negocioId, i));
		List<PrecioDeCompra> precios = ingredientes.preciosDe(negocioId, comprobanteId);
		ingredientes.anularPrecios(negocioId, comprobanteId);
		List<PrecioDeCompra> cambian = precios.stream().filter(p -> !mismo(p.vigente(), p.alAnular())).toList();
		cambian.forEach(p -> ingredientes.volverA(negocioId, p.ingredienteId(), p.alAnular()));
		avisar(negocioId, Motivo.ANULACION, comprobanteId,
				cambian.stream()
					.map(p -> new Cambio(p.ingredienteId(), p.nombre(), p.unidad(), p.vigente(), p.alAnular()))
					.toList());
	}

	/**
	 * Un solo aviso por operación, con todos los insumos ya bloqueados y cambiados. Si un insumo cambió varias
	 * veces, cuenta del primer precio al último.
	 */
	private void avisar(UUID negocioId, Motivo motivo, UUID comprobanteId, List<Cambio> cambios) {
		Map<UUID, Cambio> porInsumo = new LinkedHashMap<>();
		cambios.forEach(c -> porInsumo.merge(c.insumoId(), c,
				(uno, otro) -> new Cambio(uno.insumoId(), uno.nombre(), uno.unidad(), uno.anterior(), otro.nuevo())));
		List<Cambio> netos = porInsumo.values().stream().filter(c -> !mismo(c.anterior(), c.nuevo())).toList();
		if (!netos.isEmpty()) {
			eventos.publishEvent(new CostosCambiados(negocioId, motivo, comprobanteId, netos));
		}
	}

	private static Cambio cambio(Ingrediente antes, BigDecimal nuevo) {
		return new Cambio(antes.id(), antes.nombre(), antes.unidad(), antes.precio(), nuevo);
	}

	/** null es sin precio. */
	private static boolean mismo(BigDecimal uno, BigDecimal otro) {
		return uno == null || otro == null ? uno == otro : uno.compareTo(otro) == 0;
	}

	/** Precio con 2 decimales y mayor que cero. */
	static BigDecimal validar(BigDecimal precio) {
		if (precio == null || precio.signum() <= 0) {
			throw new ErrorDeNegocio(400, PRECIO_INVALIDO, List.of("precio"));
		}
		BigDecimal ajustado = Decimales.monto(precio).orElseThrow(() -> ServicioIngredientes.invalido("precio"));
		if (ajustado.signum() == 0) {
			throw new ErrorDeNegocio(400, PRECIO_INVALIDO, List.of("precio"));
		}
		return ajustado;
	}

}
