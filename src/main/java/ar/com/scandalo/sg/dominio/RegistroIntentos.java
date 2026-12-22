package ar.com.scandalo.sg.dominio;

import java.time.Duration;
import java.time.Instant;

/**
 * Intentos fallidos seguidos de un correo (SG-3.1): al quinto, el ingreso se bloquea 15 minutos; un
 * ingreso correcto reinicia el contador. Inmutable.
 */
public record RegistroIntentos(int intentosFallidos, Instant bloqueadoHasta) {

	public static final int MAXIMO_FALLIDOS = 5;

	public static final Duration DURACION_BLOQUEO = Duration.ofMinutes(15);

	public static RegistroIntentos nuevo() {
		return new RegistroIntentos(0, null);
	}

	public boolean bloqueado(Instant ahora) {
		return bloqueadoHasta != null && ahora.isBefore(bloqueadoHasta);
	}

	/** Si el bloqueo ya venció, el contador vuelve a 0 (CP-01.5). */
	public RegistroIntentos vigente(Instant ahora) {
		return bloqueadoHasta != null && !bloqueado(ahora) ? nuevo() : this;
	}

	public RegistroIntentos registrarFallo(Instant ahora) {
		int fallidos = intentosFallidos + 1;
		return new RegistroIntentos(fallidos, fallidos >= MAXIMO_FALLIDOS ? ahora.plus(DURACION_BLOQUEO) : null);
	}

	public RegistroIntentos reiniciar() {
		return nuevo();
	}

}
