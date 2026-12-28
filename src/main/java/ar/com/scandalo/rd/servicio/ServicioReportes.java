package ar.com.scandalo.rd.servicio;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.rd.dominio.CambioDeInsumo;
import ar.com.scandalo.rd.dominio.CambioDePlato;
import ar.com.scandalo.rd.dominio.ComprasDeProveedor;
import ar.com.scandalo.rd.dominio.ComprasDeProveedor.InsumoComprado;
import ar.com.scandalo.rd.dominio.ComprasDeProveedor.Renglon;
import ar.com.scandalo.rd.dominio.Periodo;
import ar.com.scandalo.rd.dominio.PrecioRegistrado;
import ar.com.scandalo.rd.repositorio.RepositorioReportes;
import ar.com.scandalo.rd.repositorio.RepositorioReportes.CostoRegistrado;
import ar.com.scandalo.rd.repositorio.RepositorioReportes.Facturado;

/** Reportes del plan avanzado para el Dueño y el Encargado (CU-30, RD-2, RD-3). Solo lee. */
@Service
public class ServicioReportes {

	static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	/** Proveedores con barra propia; el resto va en «Otros». */
	private static final int BARRAS = 8;

	public record Reporte<T>(LocalDate desde, LocalDate hasta, List<T> filas) {
	}

	/** {@code variacion} es el promedio de sus insumos; null si ninguno tiene con qué comparar. */
	public record Proveedor(UUID id, String nombre, int facturas, BigDecimal monto, int insumos, BigDecimal variacion) {
	}

	public record Barra(String nombre, BigDecimal monto) {
	}

	public record Compras(LocalDate desde, LocalDate hasta, BigDecimal total, List<Barra> barras,
			List<Proveedor> filas) {
	}

	/** {@code otrosConceptos} es lo facturado que no es de ningún insumo, como el IVA. */
	public record DetalleProveedor(String nombre, BigDecimal total, List<InsumoComprado> insumos,
			BigDecimal otrosConceptos) {
	}

	public record Detalle<T>(String nombre, List<T> puntos) {
	}

	private final RepositorioReportes reportes;

	private final Clock reloj;

	public ServicioReportes(RepositorioReportes reportes, Clock reloj) {
		this.reportes = reportes;
		this.reloj = reloj;
	}

	/** Primero el que más margen perdió; al final, los que no se pueden comparar y los inactivos. */
	@Transactional(readOnly = true)
	public Reporte<CambioDePlato> platos(NegocioActivo negocio, String periodo) {
		Periodo p = validar(negocio, periodo);
		return new Reporte<>(p.desde(), p.hasta(),
				reportes.platos(negocio.negocioId(), p.comienzo(ZONA), p.fin(ZONA))
					.stream()
					.sorted(Comparator.comparing(CambioDePlato::activo)
						.reversed()
						.thenComparing(CambioDePlato::variacionMargen, Comparator.nullsLast(Comparator.naturalOrder()))
						.thenComparing(CambioDePlato::nombre, String.CASE_INSENSITIVE_ORDER))
					.toList());
	}

	/** Primero el que más aumentó. */
	@Transactional(readOnly = true)
	public Reporte<CambioDeInsumo> insumos(NegocioActivo negocio, String periodo) {
		Periodo p = validar(negocio, periodo);
		return new Reporte<>(p.desde(), p.hasta(),
				reportes.insumos(negocio.negocioId(), p.comienzo(ZONA), p.fin(ZONA))
					.stream()
					.sorted(Comparator
						.comparing(CambioDeInsumo::variacion, Comparator.nullsLast(Comparator.reverseOrder()))
						.thenComparing(CambioDeInsumo::nombre, String.CASE_INSENSITIVE_ORDER))
					.toList());
	}

	@Transactional(readOnly = true)
	public Detalle<CostoRegistrado> plato(NegocioActivo negocio, UUID id, String periodo) {
		Periodo p = validar(negocio, periodo);
		UUID n = negocio.negocioId();
		String nombre = existente(reportes.nombreDePlato(n, id));
		return new Detalle<>(nombre, costos(n, id, p).getOrDefault(id, List.of()));
	}

	/** Los puntos de todos los platos, para la planilla (RD-4). */
	@Transactional(readOnly = true)
	public Map<UUID, List<CostoRegistrado>> costos(NegocioActivo negocio, String periodo) {
		return costos(negocio.negocioId(), null, validar(negocio, periodo));
	}

	private Map<UUID, List<CostoRegistrado>> costos(UUID negocioId, UUID platoId, Periodo p) {
		Map<UUID, List<CostoRegistrado>> costos = reportes.costos(negocioId, platoId, p.comienzo(ZONA), p.fin(ZONA));
		costos.values()
			.forEach(cs -> cs.replaceAll(c -> new CostoRegistrado(enPeriodo(c.fecha(), p), c.costo(), c.margen())));
		return costos;
	}

	@Transactional(readOnly = true)
	public Detalle<PrecioRegistrado> insumo(NegocioActivo negocio, UUID id, String periodo) {
		Periodo p = validar(negocio, periodo);
		UUID n = negocio.negocioId();
		String nombre = existente(reportes.nombreDeInsumo(n, id));
		return new Detalle<>(nombre, precios(n, id, p).getOrDefault(id, List.of()));
	}

	/** Los puntos de todos los insumos, para la planilla (RD-4). */
	@Transactional(readOnly = true)
	public Map<UUID, List<PrecioRegistrado>> precios(NegocioActivo negocio, String periodo) {
		return precios(negocio.negocioId(), null, validar(negocio, periodo));
	}

	private Map<UUID, List<PrecioRegistrado>> precios(UUID negocioId, UUID insumoId, Periodo p) {
		Map<UUID, List<PrecioRegistrado>> precios = reportes.precios(negocioId, insumoId, p.comienzo(ZONA),
				p.fin(ZONA));
		precios.values().forEach(rs -> rs.replaceAll(r -> new PrecioRegistrado(enPeriodo(r.fecha(), p), r.precio())));
		return precios;
	}

	@Transactional(readOnly = true)
	public Compras compras(NegocioActivo negocio, String periodo) {
		Periodo p = validar(negocio, periodo);
		List<Facturado> facturado = reportes.facturado(negocio.negocioId(), null, p);
		Map<UUID, List<Renglon>> renglones = porProveedor(negocio.negocioId(), p);
		return new Compras(p.desde(), p.hasta(), sumar(facturado), barras(facturado), facturado.stream().map(f -> {
			ComprasDeProveedor compras = ComprasDeProveedor.de(renglones.getOrDefault(f.id(), List.of()));
			return new Proveedor(f.id(), f.nombre(), f.facturas(), f.monto(), compras.insumos().size(),
					compras.variacion());
		}).toList());
	}

	@Transactional(readOnly = true)
	public DetalleProveedor proveedor(NegocioActivo negocio, UUID id, String periodo) {
		Periodo p = validar(negocio, periodo);
		UUID n = negocio.negocioId();
		String nombre = existente(reportes.nombreDeProveedor(n, id));
		BigDecimal total = sumar(reportes.facturado(n, id, p));
		return detalle(nombre, total, reportes.renglones(n, id, p));
	}

	/** El detalle de todos, en el orden de {@link #compras}, para la planilla (RD-4). */
	@Transactional(readOnly = true)
	public List<DetalleProveedor> proveedores(NegocioActivo negocio, String periodo) {
		Periodo p = validar(negocio, periodo);
		Map<UUID, List<Renglon>> renglones = porProveedor(negocio.negocioId(), p);
		return reportes.facturado(negocio.negocioId(), null, p)
			.stream()
			.map(f -> detalle(f.nombre(), f.monto(), renglones.getOrDefault(f.id(), List.of())))
			.toList();
	}

	private Map<UUID, List<Renglon>> porProveedor(UUID negocioId, Periodo p) {
		return reportes.renglones(negocioId, null, p).stream().collect(Collectors.groupingBy(Renglon::proveedorId));
	}

	private static DetalleProveedor detalle(String nombre, BigDecimal total, List<Renglon> renglones) {
		ComprasDeProveedor compras = ComprasDeProveedor.de(renglones);
		return new DetalleProveedor(nombre, total, compras.insumos(), total.subtract(compras.montoDeInsumos()));
	}

	private Periodo validar(NegocioActivo negocio, String periodo) {
		negocio.exigirRol(Rol.ENCARGADO);
		negocio.exigirPlanAvanzado();
		return Periodo.de(periodo, LocalDate.ofInstant(reloj.instant(), ZONA))
			.orElseThrow(() -> new ErrorDeNegocio(400, ManejadorDeErrores.DATOS_INVALIDOS, List.of("periodo")));
	}

	/** CP-12: lo de otro negocio no se distingue de lo que no existe. */
	private static String existente(Optional<String> nombre) {
		return nombre.orElseThrow(() -> new ErrorDeNegocio(404, "No existe."));
	}

	/** Lo que ya regía al empezar se dibuja desde el comienzo. */
	private static Instant enPeriodo(Instant fecha, Periodo p) {
		Instant comienzo = p.comienzo(ZONA);
		return fecha.isBefore(comienzo) ? comienzo : fecha;
	}

	private static List<Barra> barras(List<Facturado> facturado) {
		List<Barra> barras = new ArrayList<>(
				facturado.stream().limit(BARRAS).map(f -> new Barra(f.nombre(), f.monto())).toList());
		if (facturado.size() > BARRAS) {
			barras.add(new Barra("Otros", sumar(facturado.subList(BARRAS, facturado.size()))));
		}
		return barras;
	}

	private static BigDecimal sumar(List<Facturado> facturado) {
		return facturado.stream().map(Facturado::monto).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

}
