package ar.com.scandalo.sg.controlador;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.sg.servicio.ServicioRecuperacion;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Recuperación de la contraseña (CU-03, SG-4). Rutas públicas. */
@RestController
public class RecuperacionController {

	public record SolicitudRecuperacion(@NotBlank @Email @Size(max = 254) String email) implements ConCorreo {
	}

	public record SolicitudNuevaContrasena(@NotBlank String tokenAcceso, @NotBlank @Size(max = 72) String contrasena) {
	}

	private final ServicioRecuperacion recuperacion;

	public RecuperacionController(ServicioRecuperacion recuperacion) {
		this.recuperacion = recuperacion;
	}

	@PostMapping("/auth/recuperar")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void recuperar(@Valid @RequestBody SolicitudRecuperacion s) {
		recuperacion.recuperar(s.email());
	}

	@PostMapping("/auth/nueva-contrasena")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void nuevaContrasena(@Valid @RequestBody SolicitudNuevaContrasena s) {
		recuperacion.definirContrasena(s.tokenAcceso(), s.contrasena());
	}

}
