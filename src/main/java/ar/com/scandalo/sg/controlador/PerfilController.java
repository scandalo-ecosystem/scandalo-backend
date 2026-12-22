package ar.com.scandalo.sg.controlador;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.seguridad.Consentimientos;
import ar.com.scandalo.sg.servicio.ServicioPerfil;
import ar.com.scandalo.sg.servicio.ServicioPerfil.DatosPersonales;
import ar.com.scandalo.sg.servicio.ServicioPerfil.Perfil;
import ar.com.scandalo.sg.servicio.ServicioUsuarios;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Perfil y baja de la cuenta (CU-06, SG-7). El usuario sale siempre del token. */
@RestController
public class PerfilController {

	public record SolicitudPerfil(String nombre, Boolean recibeResumen) {
	}

	public record SolicitudContrasena(@NotBlank @Size(max = 72) String actual, @NotBlank @Size(max = 72) String nueva) {
	}

	public record SolicitudBaja(@NotBlank @Size(max = 254) String email) {
	}

	private final ServicioPerfil perfiles;

	private final ServicioUsuarios usuarios;

	public PerfilController(ServicioPerfil perfiles, ServicioUsuarios usuarios) {
		this.perfiles = perfiles;
		this.usuarios = usuarios;
	}

	@GetMapping("/me/perfil")
	public Perfil perfil(@AuthenticationPrincipal Jwt jwt) {
		return perfiles.perfil(id(jwt), Consentimientos.formasDeIngreso(jwt));
	}

	@PatchMapping("/me")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void modificar(@AuthenticationPrincipal Jwt jwt, @RequestBody SolicitudPerfil s) {
		perfiles.modificar(id(jwt), s.nombre(), s.recibeResumen());
	}

	@PostMapping("/me/contrasena")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void contrasena(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SolicitudContrasena s) {
		perfiles.cambiarContrasena(id(jwt), jwt.getTokenValue(), s.actual(), s.nueva());
	}

	@GetMapping("/me/datos")
	public DatosPersonales datos(@AuthenticationPrincipal Jwt jwt) {
		return perfiles.datos(id(jwt));
	}

	@DeleteMapping("/me")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void eliminar(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SolicitudBaja s) {
		perfiles.eliminar(id(jwt), s.email());
	}

	/** Pasa por ServicioUsuarios para que la fila exista aunque el registro se haya cortado. */
	private UUID id(Jwt jwt) {
		return usuarios
			.actual(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("email"), jwt.getClaimAsMap("user_metadata"))
			.id();
	}

}
