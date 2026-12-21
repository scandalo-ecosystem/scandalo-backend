package ar.com.scandalo.comun.controlador;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Recurso de estado para el chequeo de salud de Render y la página de estado de la web
 * (Arquitectura 4.2). No consulta la base: responde aunque la base no esté disponible.
 */
@RestController
public class EstadoController {

	private final EstadoDto estado;

	public EstadoController(@Value("${scandalo.version}") String version) {
		this.estado = new EstadoDto("scandalo-backend", version, "ok");
	}

	@GetMapping("/estado")
	public EstadoDto estado() {
		return estado;
	}

	public record EstadoDto(String servicio, String version, String estado) {
	}

}
