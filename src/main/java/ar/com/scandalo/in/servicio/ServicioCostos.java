package ar.com.scandalo.in.servicio;

import java.math.BigDecimal;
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
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.CostosCambiados;
import ar.com.scandalo.in.dominio.CostosCambiados.Cambio;
import ar.com.scandalo.in.dominio.CostosCambiados.Motivo;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.PrecioDeCompra;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.PrecioNuevo;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.Vigente;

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
		cambiar(negocio.negocioId(),
				cambios.stream().map(c -> new PrecioNuevo(c.id(), validar(c.precio()))).toList(), negocio.usuarioId());
	}

	/**
	 * Ajuste manual: cambia el costo vigente y lo agrega al historial. Con el mismo precio no hace nada. El precio ya
	 * viene validado.
	 * @throws ErrorDeNegocio 404 el insumo no existe en este negocio
	 */
	@Transactional
	public void actualizar(UUID negocioId, UUID ingredienteId, BigDecimal precio, UUID usuarioId) {
		cambiar(negocioId, List.of(new PrecioNuevo(ingredienteId, precio)), usuarioId);
	}

	private void cambiar(UUID negocioId, List<PrecioNuevo> pedidos, UUID usuarioId) {
		Set<UUID> ids = pedidos.stream().map(PrecioNuevo::insumoId).collect(Collectors.toSet());
		Map<UUID, Vigente> actuales = ingredientes.bloquear(negocioId, ids)
			.stream()
			.collect(Collectors.toMap(Vigente::id, i -> i));
		if (actuales.size() < ids.size()) {
			throw ServicioIngredientes.noExiste();
		}
		Map<UUID, BigDecimal> vigentes = new HashMap<>();
		actuales.values().forEach(i -> vigentes.put(i.id(), i.precio()));
		List<PrecioNuevo> cambian = pedidos.stream()
			.filter(p -> !mismo(vigentes.put(p.insumoId(), p.precio()), p.precio()))
			.toList();
		if (cambian.isEmpty()) {
			return;
		}
		ingredientes.registrarPrecios(negocioId, cambian, OrigenPrecio.AJUSTE_MANUAL, usuarioId, null);
		avisar(negocioId, Motivo.AJUSTE, null,
				actuales.values().stream().map(i -> cambio(i, vigentes.get(i.id()))).toList());
	}

	/**
	 * Precios de una factura que se está confirmando, por insumo (IN-2). Quedan en el historial aunque no
	 * cambien, porque ahí se ve cada compra (IN-3). {@code insumos}: lo que tenían al bloquearlos.
	 */
	@Transactional
	public void registrarCompra(NegocioActivo negocio, List<Vigente> insumos, Map<UUID, BigDecimal> precios,
			UUID comprobanteId) {
		UUID n = negocio.negocioId();
		List<Cambio> cambian = insumos.stream()
			.filter(i -> precios.containsKey(i.id()))
			.filter(i -> !mismo(i.precio(), validar(precios.get(i.id()))))
			.map(i -> cambio(i, validar(precios.get(i.id()))))
			.toList();
		ingredientes.registrarPrecios(n,
				precios.entrySet().stream().map(p -> new PrecioNuevo(p.getKey(), validar(p.getValue()))).toList(),
				OrigenPrecio.FACTURA, negocio.usuarioId(), comprobanteId);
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
		// Primero se bloquean y recién después se mira a qué precio vuelven. Van también los que solo sumaron
		// stock, que se descuenta después.
		ingredientes.bloquear(negocioId, ingredientes.insumosDe(negocioId, comprobanteId));
		List<PrecioDeCompra> precios = ingredientes.preciosDe(negocioId, comprobanteId);
		ingredientes.anularPrecios(negocioId, comprobanteId);
		List<PrecioDeCompra> cambian = precios.stream().filter(p -> !mismo(p.vigente(), p.alAnular())).toList();
		ingredientes.volverA(negocioId, cambian);
		avisar(negocioId, Motivo.ANULACION, comprobanteId,
				cambian.stream()
					.map(p -> new Cambio(p.ingredienteId(), p.nombre(), p.unidad(), p.vigente(), p.alAnular()))
					.toList());
	}

	/**
	 * Un solo aviso por operación, con todos los insumos ya bloqueados y cambiados. No cuentan los que terminaron
	 * con el precio que tenían.
	 */
	private void avisar(UUID negocioId, Motivo motivo, UUID comprobanteId, List<Cambio> cambios) {
		List<Cambio> netos = cambios.stream().filter(c -> !mismo(c.anterior(), c.nuevo())).toList();
		if (!netos.isEmpty()) {
			eventos.publishEvent(new CostosCambiados(negocioId, motivo, comprobanteId, netos));
		}
	}

	private static Cambio cambio(Vigente antes, BigDecimal nuevo) {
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
