package ar.com.scandalo.in.servicio;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Decimales;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.PrecioDeCompra;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;

/** Costo unitario vigente: todo cambio pasa por acá y queda en el historial (IN-2, RNF-12). */
@Service
public class ServicioCostos {

	public static final String PRECIO_INVALIDO = "El precio tiene que ser mayor que cero.";

	/** Precio nuevo de un insumo, tal como llega de la web. */
	public record CambioDePrecio(UUID id, BigDecimal precio) {
	}

	private final RepositorioIngredientes ingredientes;

	public ServicioCostos(RepositorioIngredientes ingredientes) {
		this.ingredientes = ingredientes;
	}

	/** Ajuste manual de uno o varios precios: se guardan todos o ninguno (IN-2). */
	@Transactional
	public void ajustar(NegocioActivo negocio, List<CambioDePrecio> cambios) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (cambios.stream().anyMatch(c -> c == null || c.id() == null)) {
			throw ServicioIngredientes.invalido("id");
		}
		// Siempre en el mismo orden, para que dos ajustes a la vez no se bloqueen entre sí.
		cambios.stream()
			.map(c -> new CambioDePrecio(c.id(), validar(c.precio())))
			.sorted(Comparator.comparing(CambioDePrecio::id))
			.toList()
			.forEach(c -> actualizar(negocio.negocioId(), c.id(), c.precio(), negocio.usuarioId()));
	}

	/**
	 * Ajuste manual: cambia el costo vigente y lo agrega al historial. Con el mismo precio no hace nada. El precio ya
	 * viene validado.
	 * @throws ErrorDeNegocio 404 el insumo no existe en este negocio
	 */
	@Transactional
	public void actualizar(UUID negocioId, UUID ingredienteId, BigDecimal precio, UUID usuarioId) {
		Ingrediente actual = ingredientes.bloquear(negocioId, ingredienteId)
			.orElseThrow(ServicioIngredientes::noExiste);
		if (actual.precio() == null || actual.precio().compareTo(precio) != 0) {
			ingredientes.registrarPrecio(negocioId, ingredienteId, precio, OrigenPrecio.AJUSTE_MANUAL, usuarioId, null);
		}
	}

	/**
	 * Precio de una factura que se está confirmando (IN-2). Queda en el historial aunque no cambie, porque
	 * ahí se ve cada compra (IN-3). El insumo ya está bloqueado.
	 */
	public void registrarCompra(NegocioActivo negocio, UUID ingredienteId, BigDecimal precio,
			UUID comprobanteId) {
		ingredientes.registrarPrecio(negocio.negocioId(), ingredienteId, validar(precio), OrigenPrecio.FACTURA,
				negocio.usuarioId(), comprobanteId);
	}

	/** Precios que dejó un comprobante y a cuál volvería cada insumo si se anula (ID-5). */
	public List<PrecioDeCompra> preciosDe(UUID negocioId, UUID comprobanteId) {
		return ingredientes.preciosDe(negocioId, comprobanteId);
	}

	/**
	 * Anula los precios de un comprobante, que ya está bloqueado: cada insumo cuyo costo vigente salió de él vuelve
	 * al anterior (ID-5).
	 */
	@Transactional
	public void anularCompra(UUID negocioId, UUID comprobanteId) {
		// Primero se bloquean, siempre en el mismo orden; recién después se mira a qué precio vuelven.
		ingredientes.preciosDe(negocioId, comprobanteId)
			.stream()
			.map(PrecioDeCompra::ingredienteId)
			.sorted()
			.forEach(i -> ingredientes.bloquear(negocioId, i));
		List<PrecioDeCompra> precios = ingredientes.preciosDe(negocioId, comprobanteId);
		ingredientes.anularPrecios(negocioId, comprobanteId);
		precios.stream()
			.filter(p -> !Objects.equals(p.vigente(), p.alAnular()))
			.forEach(p -> ingredientes.volverA(negocioId, p.ingredienteId(), p.alAnular()));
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
