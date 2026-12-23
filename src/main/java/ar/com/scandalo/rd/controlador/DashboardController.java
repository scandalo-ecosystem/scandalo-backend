package ar.com.scandalo.rd.controlador;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.an.dominio.Alerta;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pc.dominio.Margen;
import ar.com.scandalo.pc.dominio.Plato;
import ar.com.scandalo.pc.repositorio.RepositorioPlatos.Tarjeta;
import ar.com.scandalo.pc.servicio.ServicioFotos;
import ar.com.scandalo.rd.dominio.Evolucion;
import ar.com.scandalo.rd.dominio.Indicadores;
import ar.com.scandalo.rd.servicio.ServicioDashboard;
import ar.com.scandalo.rd.servicio.ServicioDashboard.Aumento;
import ar.com.scandalo.rd.servicio.ServicioDashboard.Dashboard;

/** Pantalla 04 Dashboard (CU-29, RD-1). */
@RestController
public class DashboardController {

	public record MejorPlato(UUID id, String nombre, String foto, BigDecimal costo, BigDecimal precio,
			Margen margen) {
	}

	/** Con {@code precioSugerido} el plato llega a su margen objetivo (PC-3). */
	public record PrecioRecomendado(UUID id, String nombre, String foto, BigDecimal margenObjetivo,
			BigDecimal precioSugerido) {
	}

	public record Respuesta(boolean conInsumos, boolean conPlatos, Indicadores indicadores,
			List<Evolucion.Punto> evolucion, List<Alerta> alertas, List<MejorPlato> mejores,
			List<PrecioRecomendado> precios, List<Aumento> aumentos, Integer stockBajo) {
	}

	private final ServicioDashboard servicio;

	private final ServicioFotos fotos;

	public DashboardController(ServicioDashboard servicio, ServicioFotos fotos) {
		this.servicio = servicio;
		this.fotos = fotos;
	}

	@GetMapping("/dashboard")
	public Respuesta ver(NegocioActivo negocio, @RequestParam(defaultValue = "30") int dias) {
		Dashboard d = servicio.ver(negocio, dias);
		Map<String, String> enlaces = fotos.enlaces(
				Stream.concat(d.mejores().stream().map(Tarjeta::rutaFoto), d.precios().stream().map(Plato::rutaFoto))
					.filter(Objects::nonNull)
					.distinct()
					.toList());
		return new Respuesta(d.conInsumos(), d.conPlatos(), d.indicadores(), d.evolucion(), d.alertas(),
				d.mejores()
					.stream()
					.map(t -> new MejorPlato(t.id(), t.nombre(), enlace(enlaces, t.rutaFoto()), t.costoPorPorcion(),
							t.precioCarta(), t.margen()))
					.toList(),
				d.precios()
					.stream()
					.map(p -> new PrecioRecomendado(p.id(), p.nombre(), enlace(enlaces, p.rutaFoto()),
							p.escandallo().margenObjetivo(), p.escandallo().precioSugerido()))
					.toList(),
				d.aumentos(), d.stockBajo());
	}

	private static String enlace(Map<String, String> enlaces, String ruta) {
		return ruta == null ? null : enlaces.get(ruta);
	}

}
