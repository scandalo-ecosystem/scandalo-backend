package ar.com.scandalo.in.controlador;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.PuntoPrecio;
import ar.com.scandalo.in.dominio.ResumenVariaciones;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.in.servicio.ServicioHistorial;

/** Historial de precios de un insumo y resumen de 30 días (CU-18, IN-3). */
@RestController
public class HistorialController {

	public record Renglon(Instant fecha, BigDecimal precio, BigDecimal variacion, OrigenPrecio origen,
			String proveedor) {
	}

	public record RespuestaHistorial(String nombre, Categoria categoria, Unidad unidad, BigDecimal precio,
			List<Renglon> renglones, int total, List<PuntoPrecio> puntos) {
	}

	public record Aumento(UUID id, String nombre, Categoria categoria, BigDecimal variacion) {
	}

	public record RespuestaResumen(ResumenVariaciones variaciones, List<Aumento> mayores) {
	}

	private final ServicioHistorial historial;

	public HistorialController(ServicioHistorial historial) {
		this.historial = historial;
	}

	@GetMapping("/ingredientes/{id}/historial")
	public RespuestaHistorial ver(NegocioActivo negocio, @PathVariable UUID id,
			@RequestParam(defaultValue = "1") int pagina) {
		ServicioHistorial.Historial h = historial.ver(negocio, id, pagina);
		return new RespuestaHistorial(h.insumo().nombre(), h.insumo().categoria(), h.insumo().unidad(),
				h.insumo().precio(),
				h.renglones()
					.stream()
					.map(r -> new Renglon(r.fecha(), r.precio(), r.variacion(), r.origen(), r.proveedor()))
					.toList(),
				h.total(), h.puntos());
	}

	@GetMapping("/ingredientes/resumen")
	public RespuestaResumen resumen(NegocioActivo negocio) {
		ServicioHistorial.Resumen r = historial.resumen(negocio);
		return new RespuestaResumen(r.variaciones(),
				r.mayores()
					.stream()
					.map(c -> new Aumento(c.id(), c.nombre(), c.categoria(), c.variacion()))
					.toList());
	}

}
