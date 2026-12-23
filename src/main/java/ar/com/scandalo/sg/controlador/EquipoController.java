package ar.com.scandalo.sg.controlador;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.servicio.ServicioEquipo;
import ar.com.scandalo.sg.servicio.ServicioEquipo.Equipo;
import ar.com.scandalo.sg.servicio.ServicioEquipo.Oferta;
import ar.com.scandalo.sg.servicio.ServicioUsuarios;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Usuarios del negocio y sus invitaciones (CU-05, SG-6). */
@RestController
public class EquipoController {

	public record SolicitudInvitacion(@NotBlank @Email @Size(max = 254) String email, @NotNull Rol rol) {
	}

	public record SolicitudRol(@NotNull Rol rol) {
	}

	public record SolicitudToken(@NotBlank @Size(max = 100) String token) {
	}

	/** {@code enviado} es false si quedó guardada pero el correo no salió. */
	public record RespuestaEnvio(boolean enviado) {
	}

	public record RespuestaAceptada(UUID negocioId) {
	}

	private final ServicioEquipo equipo;

	private final ServicioUsuarios usuarios;

	public EquipoController(ServicioEquipo equipo, ServicioUsuarios usuarios) {
		this.equipo = equipo;
		this.usuarios = usuarios;
	}

	@GetMapping("/negocios/{id}/usuarios")
	public Equipo ver(NegocioActivo activo, @PathVariable UUID id) {
		return equipo.ver(mismo(activo, id));
	}

	@PutMapping("/negocios/{id}/usuarios/{usuario}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cambiarRol(NegocioActivo activo, @PathVariable UUID id, @PathVariable UUID usuario,
			@Valid @RequestBody SolicitudRol s) {
		equipo.cambiarRol(mismo(activo, id), usuario, s.rol());
	}

	@DeleteMapping("/negocios/{id}/usuarios/{usuario}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void quitar(NegocioActivo activo, @PathVariable UUID id, @PathVariable UUID usuario) {
		equipo.quitar(mismo(activo, id), usuario);
	}

	@PostMapping("/negocios/{id}/invitaciones")
	@ResponseStatus(HttpStatus.CREATED)
	public RespuestaEnvio invitar(NegocioActivo activo, @PathVariable UUID id,
			@Valid @RequestBody SolicitudInvitacion s) {
		return new RespuestaEnvio(equipo.invitar(mismo(activo, id), s.email(), s.rol()));
	}

	@PostMapping("/negocios/{id}/invitaciones/{invitacion}/reenviar")
	public RespuestaEnvio reenviar(NegocioActivo activo, @PathVariable UUID id, @PathVariable UUID invitacion) {
		return new RespuestaEnvio(equipo.reenviar(mismo(activo, id), invitacion));
	}

	@PutMapping("/negocios/{id}/invitaciones/{invitacion}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cambiarRolOfrecido(NegocioActivo activo, @PathVariable UUID id, @PathVariable UUID invitacion,
			@Valid @RequestBody SolicitudRol s) {
		equipo.cambiarRolOfrecido(mismo(activo, id), invitacion, s.rol());
	}

	@DeleteMapping("/negocios/{id}/invitaciones/{invitacion}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cancelar(NegocioActivo activo, @PathVariable UUID id, @PathVariable UUID invitacion) {
		equipo.cancelar(mismo(activo, id), invitacion);
	}

	/** Pública: quien abre el enlace todavía no ingresó. */
	@PostMapping("/invitaciones/ver")
	public Oferta oferta(@Valid @RequestBody SolicitudToken s) {
		return equipo.oferta(s.token());
	}

	@PostMapping("/invitaciones/aceptar")
	public RespuestaAceptada aceptar(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody SolicitudToken s) {
		String email = jwt.getClaimAsString("email");
		UUID usuario = usuarios.actual(UUID.fromString(jwt.getSubject()), email, jwt.getClaimAsMap("user_metadata")).id();
		return new RespuestaAceptada(equipo.aceptar(usuario, email, s.token()));
	}

	/** El negocio de la ruta tiene que ser el activo, que ya se validó; otro no existe (CP-12). */
	private static NegocioActivo mismo(NegocioActivo activo, UUID id) {
		if (!activo.negocioId().equals(id)) {
			throw new ErrorDeNegocio(404, "No existe.");
		}
		return activo;
	}

}
