package ar.com.scandalo.sg.controlador;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;
import ar.com.scandalo.sg.servicio.ClienteAuth.Sesion;
import ar.com.scandalo.sg.servicio.ServicioSesion;
import ar.com.scandalo.sg.servicio.ServicioUsuarios;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Ingreso con correo, renovación, reenvío de la verificación, cierre de sesión y usuario (CU-02, CU-07). */
@RestController
public class SesionController {

	public record SolicitudIngreso(@NotBlank @Email @Size(max = 254) String email,
			@NotBlank @Size(max = 72) String contrasena) implements ConCorreo {
	}

	public record SolicitudRenovacion(@NotBlank String tokenRenovacion) {
	}

	public record SolicitudReenvio(@NotBlank @Email @Size(max = 254) String email) implements ConCorreo {
	}

	public record RespuestaSesion(String tokenAcceso, String tokenRenovacion, Instant vence) {
		static RespuestaSesion de(Sesion s) {
			return new RespuestaSesion(s.tokenAcceso(), s.tokenRenovacion(), s.vence());
		}
	}

	private final ServicioSesion sesiones;

	private final ServicioUsuarios usuarios;

	public SesionController(ServicioSesion sesiones, ServicioUsuarios usuarios) {
		this.sesiones = sesiones;
		this.usuarios = usuarios;
	}

	@PostMapping("/auth/ingresar")
	public RespuestaSesion ingresar(@Valid @RequestBody SolicitudIngreso s) {
		return RespuestaSesion.de(sesiones.ingresar(s.email(), s.contrasena()));
	}

	@PostMapping("/auth/renovar")
	public RespuestaSesion renovar(@Valid @RequestBody SolicitudRenovacion s) {
		return RespuestaSesion.de(sesiones.renovar(s.tokenRenovacion()));
	}

	@PostMapping("/auth/reenviar-verificacion")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void reenviar(@Valid @RequestBody SolicitudReenvio s) {
		sesiones.reenviarVerificacion(s.email());
	}

	@PostMapping("/auth/salir")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void salir(@AuthenticationPrincipal Jwt jwt) {
		sesiones.salir(jwt.getTokenValue());
	}

	@GetMapping("/me")
	public Usuario yo(@AuthenticationPrincipal Jwt jwt) {
		return usuarios.actual(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("email"),
				jwt.getClaimAsMap("user_metadata"));
	}

}
