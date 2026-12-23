package ar.com.scandalo.an.controlador;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.an.servicio.ServicioAlertas;
import ar.com.scandalo.an.servicio.ServicioAlertas.Bandeja;
import ar.com.scandalo.an.servicio.ServicioAlertas.Consulta;
import ar.com.scandalo.comun.negocio.NegocioActivo;

/** Pantalla «Reportes y alertas» y contador del menú (CU-27, AN-2). */
@RestController
public class AlertasController {

	/** Con {@code resuelta} en false solo queda leída. */
	public record Marca(boolean resuelta) {
	}

	public record SinLeer(int cantidad) {
	}

	private final ServicioAlertas alertas;

	public AlertasController(ServicioAlertas alertas) {
		this.alertas = alertas;
	}

	@GetMapping("/alertas")
	public Bandeja listar(NegocioActivo negocio, @RequestParam(defaultValue = "") String tipo,
			@RequestParam(defaultValue = "") String severidad, @RequestParam(required = false) Boolean leida,
			@RequestParam(defaultValue = "false") boolean resuelta, @RequestParam(defaultValue = "1") int pagina,
			@RequestParam(defaultValue = "20") int tamano) {
		return alertas.listar(negocio, new Consulta(tipo, severidad, leida, resuelta, pagina, tamano));
	}

	@GetMapping("/alertas/sin-leer")
	public SinLeer sinLeer(NegocioActivo negocio) {
		return new SinLeer(alertas.sinLeer(negocio));
	}

	@PatchMapping("/alertas/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void marcar(NegocioActivo negocio, @PathVariable UUID id, @RequestBody Marca marca) {
		alertas.marcar(negocio, id, marca.resuelta());
	}

	@PostMapping("/alertas/leidas")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void marcarLeidas(NegocioActivo negocio) {
		alertas.marcarLeidas(negocio);
	}

}
