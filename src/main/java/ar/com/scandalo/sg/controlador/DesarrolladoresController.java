package ar.com.scandalo.sg.controlador;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.sg.servicio.ServicioDesarrolladores;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Puerta de la versión de prueba publicada (acceso-desarrolladores). Rutas públicas. */
@RestController
@RequestMapping("/acceso-desarrolladores")
public class DesarrolladoresController {

	public record SolicitudAcceso(@NotBlank @Email @Size(max = 254) String email) {
	}

	public record RespuestaAcceso(boolean activo) {
	}

	private final ServicioDesarrolladores desarrolladores;

	public DesarrolladoresController(ServicioDesarrolladores desarrolladores) {
		this.desarrolladores = desarrolladores;
	}

	@GetMapping
	public RespuestaAcceso estado() {
		return new RespuestaAcceso(desarrolladores.activo());
	}

	@PostMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void pasar(@Valid @RequestBody SolicitudAcceso s,
			@RequestHeader(name = HttpHeaders.USER_AGENT, required = false) String navegador) {
		desarrolladores.pasar(s.email(), navegador);
	}

}
