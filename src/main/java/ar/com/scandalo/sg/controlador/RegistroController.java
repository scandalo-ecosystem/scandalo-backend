package ar.com.scandalo.sg.controlador;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.sg.servicio.ServicioRegistro;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Registro con correo (CU-01 S-1). Recurso público: todavía no hay sesión. */
@RestController
public class RegistroController {

	public record SolicitudRegistro(@NotBlank @Size(max = 120) String nombre,
			@NotBlank @Email @Size(max = 254) String email, @NotNull @Size(max = 72) String contrasena,
			Boolean aceptaDocumentos) implements ConCorreo {
	}

	public record RespuestaRegistro(String email) {
	}

	private final ServicioRegistro servicio;

	public RegistroController(ServicioRegistro servicio) {
		this.servicio = servicio;
	}

	@PostMapping("/auth/registrar")
	@ResponseStatus(HttpStatus.CREATED)
	public RespuestaRegistro registrar(@Valid @RequestBody SolicitudRegistro solicitud) {
		servicio.registrar(solicitud.email(), solicitud.contrasena(), solicitud.nombre(),
				Boolean.TRUE.equals(solicitud.aceptaDocumentos()));
		return new RespuestaRegistro(solicitud.email().strip().toLowerCase(java.util.Locale.ROOT));
	}

}
