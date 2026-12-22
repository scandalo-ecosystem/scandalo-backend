package ar.com.scandalo.sg.controlador;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Consentimientos;
import ar.com.scandalo.sg.servicio.ServicioConsentimiento;

/** Pantalla «Un paso más»: aceptar los documentos legales o cancelar (CU-01 S-2). */
@RestController
@RequestMapping("/me/consentimiento")
public class ConsentimientoController {

	public record SolicitudConsentimiento(Boolean aceptaDocumentos) {
	}

	public record EstadoConsentimiento(String email, boolean pendiente) {
	}

	private final ServicioConsentimiento servicio;

	private final Consentimientos consentimientos;

	public ConsentimientoController(ServicioConsentimiento servicio, Consentimientos consentimientos) {
		this.servicio = servicio;
		this.consentimientos = consentimientos;
	}

	@GetMapping
	public EstadoConsentimiento estado(@AuthenticationPrincipal Jwt jwt) {
		return new EstadoConsentimiento(jwt.getClaimAsString("email"), consentimientos.pendiente(jwt));
	}

	/** Repetir la aceptación no cambia nada. */
	@PostMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void aceptar(@AuthenticationPrincipal Jwt jwt, @RequestBody SolicitudConsentimiento s) {
		if (consentimientos.pendiente(jwt)) {
			servicio.aceptar(UUID.fromString(jwt.getSubject()), jwt.getClaimAsString("email"),
					jwt.getClaimAsMap("user_metadata"), jwt.getTokenValue(), Boolean.TRUE.equals(s.aceptaDocumentos()));
		}
	}

	@DeleteMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void cancelar(@AuthenticationPrincipal Jwt jwt) {
		if (!consentimientos.pendiente(jwt)) {
			throw new ErrorDeNegocio(409, ServicioConsentimiento.CUENTA_EN_USO);
		}
		servicio.cancelar(UUID.fromString(jwt.getSubject()), jwt.getTokenValue());
	}

}
