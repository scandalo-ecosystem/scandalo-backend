package ar.com.scandalo.rd.servicio;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.an.dominio.Alerta;
import ar.com.scandalo.an.dominio.TipoAlerta;
import ar.com.scandalo.an.repositorio.RepositorioAlertas;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.pc.dominio.Margen.Nivel;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Filtro;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Orden;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Tarjeta;
import ar.com.scandalo.rd.dominio.Evolucion;
import ar.com.scandalo.rd.dominio.Indicadores;
import ar.com.scandalo.rd.dominio.Indicadores.PlatoAnalizado;
import ar.com.scandalo.rd.dominio.PreciosDeInsumo;
import ar.com.scandalo.rd.repositorio.RepositorioDashboard;
import ar.com.scandalo.rd.repositorio.RepositorioDashboard.Situacion;

/** Primera pantalla del Dueño y del Encargado (CU-29, RD-1). Solo lee. */
@Service
public class ServicioDashboard {

	public static final Set<Integer> PERIODOS = Set.of(30, 90, 180, 365);

	/** Contra cuándo se comparan los indicadores y se buscan los aumentos, sin importar el período del gráfico. */
	private static final Duration MES = Duration.ofDays(30);

	private static final int MEJORES = 4;

	private static final int ALERTAS = 3;

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	/** Un insumo que subió y a cuántos platos activos les cambió el costo; {@code variacion} en porcentaje. */
	public record Aumento(UUID id, String nombre, BigDecimal variacion, int platos) {
	}

	/**
	 * {@code precios} son los platos por debajo de su margen objetivo, el más alejado primero; vacío para el
	 * Encargado. {@code stockBajo} es null en el plan básico.
	 */
	public record Dashboard(boolean conInsumos, boolean conPlatos, Indicadores indicadores,
			List<Evolucion.Punto> evolucion, List<Alerta> alertas, List<Tarjeta> mejores, List<Plato> precios,
			List<Aumento> aumentos, Integer stockBajo) {
	}

	private final RepositorioDashboard dashboard;

	private final RepositorioPlatos platos;

	private final RepositorioAlertas alertas;

	private final RepositorioIngredientes ingredientes;

	private final Clock reloj;

	public ServicioDashboard(RepositorioDashboard dashboard, RepositorioPlatos platos, RepositorioAlertas alertas,
			RepositorioIngredientes ingredientes, Clock reloj) {
		this.dashboard = dashboard;
		this.platos = platos;
		this.alertas = alertas;
		this.ingredientes = ingredientes;
		this.reloj = reloj;
	}

	/** {@code dias} es el período del gráfico: 30, 90, 180 o 365. */
	@Transactional(readOnly = true)
	public Dashboard ver(NegocioActivo negocio, int dias) {
		negocio.exigirRol(Rol.ENCARGADO);
		if (!PERIODOS.contains(dias)) {
			throw new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of("dias"));
		}
		UUID n = negocio.negocioId();
		Instant haceUnMes = reloj.instant().minus(MES);
		LocalDate hoy = LocalDate.ofInstant(reloj.instant(), ZONA);
		LocalDate desde = hoy.minusDays(dias);
		Situacion situacion = dashboard.situacion(n);
		List<Tarjeta> analizados = platos.listar(n, new Filtro("", null, true, null, Orden.MARGEN_DESC),
				Integer.MAX_VALUE, 0);
		List<PreciosDeInsumo> precios = dashboard.precios(n, desde.atStartOfDay(ZONA).toInstant());
		return new Dashboard(situacion.conInsumos(), situacion.conPlatos(),
				Indicadores.de(
						analizados.stream().map(t -> new PlatoAnalizado(t.costoPorPorcion(), t.precioCarta())).toList(),
						dashboard.analizadosEn(n, haceUnMes)),
				Evolucion.de(precios, desde, hoy, ZONA), alertas.ultimas(n, TipoAlerta.visibles(negocio.rol()), ALERTAS),
				analizados.stream().limit(MEJORES).toList(),
				negocio.rol().alcanza(Rol.DUENO) ? debajoDelObjetivo(n, analizados) : List.of(),
				aumentos(n, precios, haceUnMes, situacion.umbral()),
				negocio.plan() == Plan.AVANZADO ? ingredientes.contar(n, "", null, true) : null);
	}

	private List<Plato> debajoDelObjetivo(UUID n, List<Tarjeta> analizados) {
		return platos
			.buscar(n, analizados.stream().filter(t -> t.margen().nivel() != Nivel.EN_RANGO).map(Tarjeta::id).toList())
			.stream()
			.filter(p -> p.margen() != null && p.margen().nivel() != Nivel.EN_RANGO)
			.sorted(Comparator.comparing((Plato p) -> p.margen().real().subtract(p.escandallo().margenObjetivo()))
				.thenComparing(Plato::nombre))
			.toList();
	}

	private List<Aumento> aumentos(UUID n, List<PreciosDeInsumo> precios, Instant desde, BigDecimal umbral) {
		List<PreciosDeInsumo> suben = precios.stream().filter(p -> {
			BigDecimal v = p.variacionDesde(desde);
			return v != null && v.signum() > 0 && v.compareTo(umbral) >= 0;
		}).toList();
		Map<UUID, Integer> usos = dashboard.platosActivos(n, suben.stream().map(PreciosDeInsumo::id).toList());
		return suben.stream()
			.filter(p -> usos.containsKey(p.id()))
			.map(p -> new Aumento(p.id(), p.nombre(), p.variacionDesde(desde), usos.get(p.id())))
			.sorted(Comparator.comparing(Aumento::variacion).reversed().thenComparing(Aumento::nombre))
			.toList();
	}

}
