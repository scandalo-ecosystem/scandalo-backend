package ar.com.scandalo.pc.servicio;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.servicio.ServicioStock;
import ar.com.scandalo.in.servicio.ServicioStock.SalidaPorVenta;
import ar.com.scandalo.in.servicio.ServicioStock.TrasLasVentas;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos;
import ar.com.scandalo.pc.repositorio.RepositorioVentas;
import ar.com.scandalo.pc.repositorio.RepositorioVentas.PlatoDelDia;
import ar.com.scandalo.pc.repositorio.RepositorioVentas.Venta;

/**
 * Ventas del día y su salida de stock (CU-19, IN-5). Está en Platos porque necesita las recetas; el stock lo
 * mueve {@link ServicioStock}.
 */
@Service
public class ServicioVentas {

	public static final String DIA_INVALIDO = "Elegí un día entre hoy y hace 7 días.";

	public static final String CANTIDAD_INVALIDA = "Escribí un número entero, de 0 a 99.999.";

	public static final String CAMBIARON = "Las ventas cambiaron mientras tanto. Revisalas y guardá de nuevo.";

	public static final String CAMBIO_LA_RECETA = "Una receta cambió mientras tanto. Guardá de nuevo.";

	static final int DIAS_ATRAS = 7;

	private static final BigDecimal MAXIMO = BigDecimal.valueOf(99_999);

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	/** {@code total} es el del día y {@code visto}, el que tenía en pantalla quien lo carga. */
	public record TotalDePlato(UUID platoId, BigDecimal total, BigDecimal visto) {
	}

	/** Los platos que cambiaron en un día. */
	public record Carga(LocalDate fecha, List<TotalDePlato> platos) {
	}

	/** {@code editable} si el plan y la fecha permiten cambiarlo. */
	public record Dia(LocalDate fecha, LocalDate hoy, boolean editable, List<PlatoDelDia> platos) {
	}

	private record Cambio(int total, int visto) {
	}

	private final RepositorioVentas ventas;

	private final RepositorioPlatos platos;

	private final ServicioStock stock;

	private final Clock reloj;

	public ServicioVentas(RepositorioVentas ventas, RepositorioPlatos platos, ServicioStock stock, Clock reloj) {
		this.ventas = ventas;
		this.platos = platos;
		this.stock = stock;
		this.reloj = reloj;
	}

	/** Las ventas de un día, hoy si {@code fecha} es null; las de antes se consultan, también en el plan básico. */
	@Transactional(readOnly = true)
	public Dia ver(NegocioActivo negocio, LocalDate fecha) {
		negocio.exigirRol(Rol.ENCARGADO);
		LocalDate hoy = hoy();
		LocalDate dia = fecha == null ? hoy : fecha;
		if (dia.isAfter(hoy)) {
			throw new ErrorDeNegocio(400, DIA_INVALIDO, List.of("fecha"));
		}
		boolean editable = negocio.plan() == Plan.AVANZADO && sePuedeCargar(dia, hoy);
		return new Dia(dia, hoy, editable, ventas.delDia(negocio.negocioId(), dia, editable));
	}

	/**
	 * Deja el total del día de cada plato y mueve del stock solo la diferencia, todo junto o nada.
	 * @throws ErrorDeNegocio 409 si un total no es el que vio el usuario, con cada plato y su total vigente en los
	 * detalles: otra persona lo cambió o es la misma carga repetida
	 */
	@Transactional
	public TrasLasVentas guardar(NegocioActivo negocio, Carga carga) {
		negocio.exigirRol(Rol.ENCARGADO);
		negocio.exigirPlanAvanzado();
		if (carga.fecha() == null || !sePuedeCargar(carga.fecha(), hoy())) {
			throw new ErrorDeNegocio(400, DIA_INVALIDO, List.of("fecha"));
		}
		Map<UUID, Cambio> cambios = validar(carga.platos());
		UUID n = negocio.negocioId();

		// Primero los insumos y después los platos, como en el resto del sistema.
		Set<UUID> bloqueados = new HashSet<>(ventas.insumos(n, carga.fecha(), cambios.keySet()));
		stock.bloquear(negocio, bloqueados);
		Map<UUID, Plato> recetas = new HashMap<>();
		platos.bloquear(n, cambios.keySet()).forEach(p -> recetas.put(p.id(), p));
		if (recetas.size() < cambios.size()) {
			throw ServicioPlatos.noExiste();
		}
		Map<UUID, Venta> anotadas = ventas.anotadas(n, carga.fecha(), cambios.keySet());
		exigirLoVisto(cambios, anotadas);
		recetas.values().stream().filter(p -> !p.activo() && !anotadas.containsKey(p.id())).findFirst().ifPresent(p -> {
			throw new ErrorDeNegocio(409, "«" + p.nombre() + "» está inactivo. Activalo para anotar sus ventas.");
		});
		cambios.values().removeIf(c -> c.total() == c.visto());
		if (cambios.isEmpty()) {
			return new TrasLasVentas(List.of(), List.of());
		}

		Map<UUID, Integer> totales = new LinkedHashMap<>();
		cambios.forEach((id, c) -> totales.put(id, c.total()));
		Map<UUID, UUID> ids = ventas.guardar(n, carga.fecha(), totales, negocio.usuarioId());
		Map<UUID, Map<UUID, BigDecimal>> movido = ventas.movido(n, ids.values());
		List<SalidaPorVenta> salidas = new ArrayList<>();
		cambios.forEach((id, c) -> {
			UUID venta = ids.get(id);
			Map<UUID, BigDecimal> porInsumo = c.total() > c.visto()
					? recetas.get(id).escandallo().consumo(c.total() - c.visto())
					: aDevolver(movido.getOrDefault(venta, Map.of()), c);
			if (!bloqueados.containsAll(porInsumo.keySet())) {
				throw new ErrorDeNegocio(409, CAMBIO_LA_RECETA);
			}
			porInsumo.forEach((insumo, cantidad) -> salidas.add(new SalidaPorVenta(venta, insumo, cantidad)));
		});
		return stock.registrarVentas(negocio, salidas);
	}

	/** La parte de lo que esa venta descontó, en negativo; la receta pudo cambiar desde entonces. */
	private static Map<UUID, BigDecimal> aDevolver(Map<UUID, BigDecimal> movido, Cambio c) {
		BigDecimal menos = BigDecimal.valueOf(c.visto() - c.total());
		Map<UUID, BigDecimal> devuelto = new HashMap<>();
		movido.forEach((insumo, cantidad) -> devuelto.put(insumo,
				cantidad.multiply(menos).divide(BigDecimal.valueOf(c.visto()), 3, RoundingMode.HALF_UP)));
		return devuelto;
	}

	private static void exigirLoVisto(Map<UUID, Cambio> cambios, Map<UUID, Venta> anotadas) {
		List<String> distintos = new ArrayList<>();
		cambios.forEach((id, c) -> {
			Venta venta = anotadas.get(id);
			int vigente = venta == null ? 0 : venta.total();
			if (vigente != c.visto()) {
				distintos.add(id.toString());
				distintos.add(String.valueOf(vigente));
			}
		});
		if (!distintos.isEmpty()) {
			throw new ErrorDeNegocio(409, CAMBIARON, distintos);
		}
	}

	private static Map<UUID, Cambio> validar(List<TotalDePlato> platos) {
		if (platos == null || platos.isEmpty()) {
			throw ServicioPlatos.invalido("platos");
		}
		Map<UUID, Cambio> cambios = new LinkedHashMap<>();
		List<String> malos = new ArrayList<>();
		for (TotalDePlato p : platos) {
			if (p == null || p.platoId() == null || !entero(p.visto())) {
				throw ServicioPlatos.invalido("platos");
			}
			if (!entero(p.total())) {
				malos.add(p.platoId().toString());
			}
			else if (cambios.put(p.platoId(), new Cambio(p.total().intValue(), p.visto().intValue())) != null) {
				throw ServicioPlatos.invalido("platos");
			}
		}
		if (!malos.isEmpty()) {
			throw new ErrorDeNegocio(400, CANTIDAD_INVALIDA, malos);
		}
		return cambios;
	}

	private static boolean entero(BigDecimal valor) {
		// El rango va primero: 1e-999999999 agotaría la memoria al buscarle los decimales.
		return valor != null && valor.signum() >= 0 && valor.compareTo(MAXIMO) <= 0
				&& (valor.signum() == 0 || valor.scale() <= 30 && valor.stripTrailingZeros().scale() <= 0);
	}

	private static boolean sePuedeCargar(LocalDate dia, LocalDate hoy) {
		return !dia.isAfter(hoy) && !dia.isBefore(hoy.minusDays(DIAS_ATRAS));
	}

	private LocalDate hoy() {
		return LocalDate.now(reloj.withZone(ZONA));
	}

}
