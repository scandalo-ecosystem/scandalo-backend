package ar.com.scandalo.rd.servicio;

import static java.util.Arrays.asList;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.rd.dominio.CambioDeInsumo;
import ar.com.scandalo.rd.dominio.CambioDePlato;
import ar.com.scandalo.rd.dominio.PrecioRegistrado;
import ar.com.scandalo.rd.repositorio.RepositorioReportes.CostoRegistrado;
import ar.com.scandalo.rd.servicio.Planilla.Columna;
import ar.com.scandalo.rd.servicio.Planilla.Tabla;
import ar.com.scandalo.rd.servicio.Planilla.Tipo;
import ar.com.scandalo.rd.servicio.ServicioReportes.Compras;
import ar.com.scandalo.rd.servicio.ServicioReportes.DetalleProveedor;
import ar.com.scandalo.rd.servicio.ServicioReportes.Reporte;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NegocioDelUsuario;

/**
 * Descarga de los reportes en Excel (CU-31, RD-4). Los números, el rol y el plan salen de {@link ServicioReportes},
 * así la planilla no puede diferir de la pantalla.
 */
@Service
public class ExportadorReportes {

	private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

	public record Archivo(String nombre, byte[] contenido) {
	}

	private final ServicioReportes reportes;

	private final RepositorioNegocios negocios;

	public ExportadorReportes(ServicioReportes reportes, RepositorioNegocios negocios) {
		this.reportes = reportes;
		this.negocios = negocios;
	}

	/** Todo se lee como estaba en un mismo instante, para que el detalle cierre con el resumen. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public Archivo exportar(NegocioActivo negocio, String tipo, String periodo) {
		return switch (tipo) {
			case "costos-margenes" -> platos(negocio, tipo, periodo);
			case "precios-insumos" -> insumos(negocio, tipo, periodo);
			case "compras-proveedor" -> compras(negocio, tipo, periodo);
			default -> throw new ErrorDeNegocio(404, "No existe.");
		};
	}

	private Archivo platos(NegocioActivo negocio, String tipo, String periodo) {
		Reporte<CambioDePlato> reporte = reportes.platos(negocio, periodo);
		Map<UUID, List<CostoRegistrado>> costos = reportes.costos(negocio, periodo);
		Tabla resumen = new Tabla(
				List.of(new Columna("Plato", Tipo.TEXTO), new Columna("Estado", Tipo.ETIQUETA),
						new Columna("Con datos desde", Tipo.FECHA), new Columna("Costo al comienzo", Tipo.IMPORTE),
						new Columna("Costo", Tipo.IMPORTE), new Columna("Variación", Tipo.PORCENTAJE),
						new Columna("Margen al comienzo", Tipo.PORCENTAJE), new Columna("Margen", Tipo.PORCENTAJE),
						new Columna("Diferencia (puntos)", Tipo.PUNTOS)),
				reporte.filas()
					.stream()
					.map(p -> asList((Object) p.nombre(), p.activo() ? "Activo" : "Inactivo", fecha(p.desde()),
							p.costoInicial(), p.costoFinal(), p.variacionCosto(), p.margenInicial(), p.margenFinal(),
							p.variacionMargen()))
					.toList());
		Tabla detalle = new Tabla(
				List.of(new Columna("Plato", Tipo.TEXTO), new Columna("Desde el", Tipo.FECHA),
						new Columna("Costo", Tipo.IMPORTE), new Columna("Margen", Tipo.PORCENTAJE)),
				reporte.filas()
					.stream()
					.flatMap(p -> costos.getOrDefault(p.id(), List.of())
						.stream()
						.map(c -> asList((Object) p.nombre(), fecha(c.fecha()), c.costo(), c.margen())))
					.toList());
		return archivo(negocio, tipo, "Costos y márgenes por plato", reporte.desde(), reporte.hasta(), resumen, detalle);
	}

	private Archivo insumos(NegocioActivo negocio, String tipo, String periodo) {
		Reporte<CambioDeInsumo> reporte = reportes.insumos(negocio, periodo);
		Map<UUID, List<PrecioRegistrado>> precios = reportes.precios(negocio, periodo);
		Tabla resumen = new Tabla(
				List.of(new Columna("Insumo", Tipo.TEXTO), new Columna("Unidad", Tipo.ETIQUETA),
						new Columna("Con datos desde", Tipo.FECHA), new Columna("Precio al comienzo", Tipo.IMPORTE),
						new Columna("Precio", Tipo.IMPORTE), new Columna("Variación", Tipo.PORCENTAJE)),
				reporte.filas()
					.stream()
					.map(i -> asList((Object) i.nombre(), i.unidad().simbolo(), fecha(i.desde()), i.inicial(), i.ultimo(),
							i.variacion()))
					.toList());
		Tabla detalle = new Tabla(
				List.of(new Columna("Insumo", Tipo.TEXTO), new Columna("Unidad", Tipo.ETIQUETA),
						new Columna("Desde el", Tipo.FECHA), new Columna("Precio", Tipo.IMPORTE)),
				reporte.filas()
					.stream()
					.flatMap(i -> precios.getOrDefault(i.id(), List.of())
						.stream()
						.map(p -> asList((Object) i.nombre(), i.unidad().simbolo(), fecha(p.fecha()), p.precio())))
					.toList());
		return archivo(negocio, tipo, "Evolución de precios de insumos", reporte.desde(), reporte.hasta(), resumen,
				detalle);
	}

	private Archivo compras(NegocioActivo negocio, String tipo, String periodo) {
		Compras reporte = reportes.compras(negocio, periodo);
		List<List<Object>> filas = new ArrayList<>(reporte.filas()
			.stream()
			.map(p -> asList((Object) p.nombre(), p.monto(), p.facturas(), p.insumos(), p.variacion()))
			.toList());
		if (!filas.isEmpty()) {
			filas.add(asList("Total", reporte.total(), null, null, null));
		}
		Tabla resumen = new Tabla(
				List.of(new Columna("Proveedor", Tipo.TEXTO), new Columna("Monto", Tipo.IMPORTE),
						new Columna("Facturas", Tipo.CANTIDAD), new Columna("Insumos", Tipo.CANTIDAD),
						new Columna("Variación de precios", Tipo.PORCENTAJE)),
				filas);
		List<List<Object>> comprado = new ArrayList<>();
		for (DetalleProveedor p : reportes.proveedores(negocio, periodo)) {
			p.insumos()
				.forEach(i -> comprado.add(asList(p.nombre(), i.nombre(), i.cantidad(), i.unidad().simbolo(), i.monto(),
						i.variacion())));
			if (p.otrosConceptos().compareTo(BigDecimal.ZERO) != 0) {
				comprado.add(asList(p.nombre(), "IVA y otros conceptos", null, null, p.otrosConceptos(), null));
			}
		}
		Tabla detalle = new Tabla(List.of(new Columna("Proveedor", Tipo.TEXTO), new Columna("Insumo", Tipo.TEXTO),
				new Columna("Cantidad", Tipo.CANTIDAD), new Columna("Unidad", Tipo.ETIQUETA),
				new Columna("Monto", Tipo.IMPORTE), new Columna("Variación", Tipo.PORCENTAJE)), comprado);
		return archivo(negocio, tipo, "Compras por proveedor", reporte.desde(), reporte.hasta(), resumen, detalle);
	}

	private Archivo archivo(NegocioActivo activo, String tipo, String titulo, LocalDate desde, LocalDate hasta,
			Tabla resumen, Tabla detalle) {
		NegocioDelUsuario negocio = negocios.buscar(activo.usuarioId(), activo.negocioId())
			.orElseThrow(() -> new ErrorDeNegocio(404, "No existe."));
		Planilla planilla = new Planilla(List.of(List.of("Reporte", titulo), List.of("Negocio", negocio.nombre()),
				List.of("Período", "Del " + DIA.format(desde) + " al " + DIA.format(hasta)),
				List.of("Moneda", negocio.moneda().name())), resumen, detalle);
		return new Archivo("%s_%s_%s.xlsx".formatted(tipo, desde, hasta), planilla.escribir());
	}

	private static LocalDateTime fecha(Instant instante) {
		return instante == null ? null : LocalDateTime.ofInstant(instante, ServicioReportes.ZONA);
	}

}
