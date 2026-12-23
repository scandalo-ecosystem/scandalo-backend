package ar.com.scandalo.pc.controlador;

import java.time.LocalDate;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.servicio.ServicioStock.TrasLasVentas;
import ar.com.scandalo.pc.servicio.ServicioVentas;
import ar.com.scandalo.pc.servicio.ServicioVentas.Carga;
import ar.com.scandalo.pc.servicio.ServicioVentas.Dia;

/** Ventas del día (CU-19, IN-5). */
@RestController
public class VentasController {

	private final ServicioVentas ventas;

	public VentasController(ServicioVentas ventas) {
		this.ventas = ventas;
	}

	/** Sin {@code fecha}, hoy. */
	@GetMapping("/ventas")
	public Dia ver(NegocioActivo negocio, @RequestParam(required = false) LocalDate fecha) {
		return ventas.ver(negocio, fecha);
	}

	@PostMapping("/ventas")
	public TrasLasVentas guardar(NegocioActivo negocio, @RequestBody Carga carga) {
		return ventas.guardar(negocio, carga);
	}

}
