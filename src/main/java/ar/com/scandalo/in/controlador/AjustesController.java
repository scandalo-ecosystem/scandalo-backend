package ar.com.scandalo.in.controlador;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.servicio.ServicioStock;
import ar.com.scandalo.in.servicio.ServicioStock.Ajustado;
import ar.com.scandalo.in.servicio.ServicioStock.Ajuste;

/** Mermas y recuentos, también del Cocinero (CU-20, IN-6). La respuesta no trae costos (CP-11). */
@RestController
public class AjustesController {

	private final ServicioStock stock;

	public AjustesController(ServicioStock stock) {
		this.stock = stock;
	}

	@PostMapping("/ajustes")
	public Ajustado ajustar(NegocioActivo negocio, @RequestBody Ajuste ajuste) {
		return stock.ajustar(negocio, ajuste);
	}

}
