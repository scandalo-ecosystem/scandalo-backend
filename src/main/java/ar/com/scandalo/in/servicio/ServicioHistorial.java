package ar.com.scandalo.in.servicio;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.in.dominio.Comparacion;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.PuntoPrecio;
import ar.com.scandalo.in.dominio.RenglonHistorial;
import ar.com.scandalo.in.dominio.ResumenVariaciones;
import ar.com.scandalo.in.dominio.Variacion;
import ar.com.scandalo.in.repositorio.RepositorioHistorial;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;

/** Historial de precios y variación de los últimos 30 días (CU-18, IN-3). */
@Service
public class ServicioHistorial {

	public static final Duration PERIODO = Duration.ofDays(30);

	public static final int POR_PAGINA = 20;

	static final int PUNTOS_GRAFICO = 100;

	/** Puntos del gráfico chico de la lista. */
	static final int PUNTOS_LISTA = 12;

	private static final int MAYORES = 5;

	private static final Comparator<Comparacion> POR_AUMENTO = Comparator.comparing(Comparacion::variacion)
		.reversed()
		.thenComparing(Comparacion::nombre);

	/** Variación del período con los precios que la explican. */
	public record Evolucion(BigDecimal variacion, List<BigDecimal> precios) {

		static final Evolucion SIN_ACTUALIZAR = new Evolucion(null, List.of());

		static Evolucion de(List<PuntoPrecio> puntos) {
			List<BigDecimal> precios = puntos.stream().map(PuntoPrecio::precio).toList();
			BigDecimal variacion = Variacion.entre(precios.getFirst(), precios.getLast());
			if (precios.size() <= PUNTOS_LISTA) {
				return new Evolucion(variacion, precios);
			}
			// El primero es el de referencia: se conserva junto con los más recientes.
			List<BigDecimal> algunos = new ArrayList<>(precios.subList(0, 1));
			algunos.addAll(precios.subList(precios.size() - PUNTOS_LISTA + 1, precios.size()));
			return new Evolucion(variacion, algunos);
		}
	}

	public record Historial(Ingrediente insumo, List<RenglonHistorial> renglones, int total,
			List<PuntoPrecio> puntos) {
	}

	public record Resumen(ResumenVariaciones variaciones, List<Comparacion> mayores) {
	}

	private final RepositorioHistorial historial;

	private final RepositorioIngredientes ingredientes;

	private final Clock reloj;

	public ServicioHistorial(RepositorioHistorial historial, RepositorioIngredientes ingredientes, Clock reloj) {
		this.historial = historial;
		this.ingredientes = ingredientes;
		this.reloj = reloj;
	}

	@Transactional(readOnly = true)
	public Historial ver(NegocioActivo negocio, UUID ingredienteId, int pagina) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (pagina < 1) {
			throw ServicioIngredientes.invalido("pagina");
		}
		UUID n = negocio.negocioId();
		Ingrediente insumo = ingredientes.buscar(n, List.of(ingredienteId))
			.stream()
			.findFirst()
			.orElseThrow(ServicioIngredientes::noExiste);
		return new Historial(insumo,
				historial.renglones(n, ingredienteId, POR_PAGINA, (pagina - 1L) * POR_PAGINA),
				historial.contar(n, ingredienteId), historial.ultimos(n, ingredienteId, PUNTOS_GRAFICO));
	}

	@Transactional(readOnly = true)
	public Resumen resumen(NegocioActivo negocio) {
		negocio.exigirRol(Rol.ENCARGADO);
		List<Comparacion> todos = historial.comparaciones(negocio.negocioId(), "", null, inicio());
		return new Resumen(ResumenVariaciones.de(todos),
				todos.stream().filter(Comparacion::aumento).sorted(POR_AUMENTO).limit(MAYORES).toList());
	}

	/** Insumos que aumentaron en el período, de mayor a menor. */
	List<UUID> aumentos(NegocioActivo negocio, String buscar, Categoria categoria) {
		negocio.exigirRol(Rol.ENCARGADO);
		return historial.comparaciones(negocio.negocioId(), buscar, categoria, inicio())
			.stream()
			.filter(Comparacion::aumento)
			.sorted(POR_AUMENTO)
			.map(Comparacion::id)
			.toList();
	}

	/** Evolución de los insumos que tuvieron algún precio nuevo en el período. */
	Map<UUID, Evolucion> evoluciones(NegocioActivo negocio, Collection<UUID> ids) {
		return historial.evoluciones(negocio.negocioId(), ids, inicio())
			.entrySet()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, e -> Evolucion.de(e.getValue())));
	}

	private Instant inicio() {
		return reloj.instant().minus(PERIODO);
	}

}
