package ar.com.scandalo.sg.servicio;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Controles;
import ar.com.scandalo.sg.repositorio.RepositorioDesarrolladores;
import ar.com.scandalo.sg.repositorio.RepositorioDesarrolladores.Evento;

/**
 * Puerta de la versión de prueba publicada (acceso-desarrolladores). El correo deja pasar a la pantalla
 * de ingreso, no inicia una sesión: la identidad la comprueba Supabase Auth como siempre. Apagada por
 * defecto: solo la prende ACCESO_DESARROLLADORES.
 */
@Service
public class ServicioDesarrolladores {

	public static final String NO_AUTORIZADO = "Este correo no está autorizado para usar la versión de prueba.";

	/** Código en los detalles de la respuesta 403, para que la web vuelva a la puerta. */
	public static final String CODIGO = "desarrollador_no_autorizado";

	public static final String DEMASIADOS_INTENTOS = "Hubo demasiados intentos. Esperá un minuto y volvé a probar.";

	static final int RECHAZOS_POR_MINUTO = 10;

	static final Duration CONSERVACION = Duration.ofDays(90);

	private static final Duration MINUTO = Duration.ofMinutes(1);

	private static final int LARGO_NAVEGADOR = 300;

	private static final int LARGO_CORREO = 254;

	private final RepositorioDesarrolladores repositorio;

	private final Clock reloj;

	private final boolean activo;

	/** Sesiones ya anotadas, para no escribir en la base en cada solicitud. */
	private final Set<UUID> anotadas = ConcurrentHashMap.newKeySet();

	public ServicioDesarrolladores(RepositorioDesarrolladores repositorio, Clock reloj,
			@Value("${scandalo.acceso-desarrolladores}") boolean activo) {
		this.repositorio = repositorio;
		this.reloj = reloj;
		this.activo = activo;
	}

	public boolean activo() {
		return activo;
	}

	/** @throws ErrorDeNegocio 403 si no está en la lista; 429 si hubo demasiados rechazos */
	public void pasar(String email, String navegador) {
		if (!activo) {
			return;
		}
		String correo = exigir(email, navegador);
		Instant ahora = reloj.instant();
		if (!repositorio.pasoDesde(correo, ahora.minus(MINUTO))) {
			anotar(correo, Evento.PASO, navegador, null, ahora);
		}
	}

	/** Registro, ingreso y recuperación: se controla antes de llamar a Supabase. */
	public void controlarCorreo(String email, String navegador) {
		if (activo) {
			exigir(email, navegador);
		}
	}

	/**
	 * Solicitudes con sesión, también las que entraron con Google sin pasar por el backend.
	 * @param autorizado si el correo está en la lista, según los controles de la solicitud
	 */
	public void controlarSesion(String email, boolean autorizado, UUID sesionId, String navegador) {
		if (!activo) {
			return;
		}
		String correo = normalizar(email);
		Instant ahora = reloj.instant();
		if (!autorizado) {
			if (!enTope(ahora)) {
				anotar(correo, Evento.SOLICITUD_RECHAZADA, navegador, null, ahora);
			}
			throw noAutorizado();
		}
		if (sesionId != null && !anotadas.contains(sesionId)) {
			anotar(correo, Evento.INGRESO, navegador, sesionId, ahora);
			anotadas.add(sesionId);
		}
	}

	private String exigir(String email, String navegador) {
		String correo = normalizar(email);
		if (repositorio.autorizado(correo)) {
			return correo;
		}
		Instant ahora = reloj.instant();
		if (enTope(ahora)) {
			throw new ErrorDeNegocio(429, DEMASIADOS_INTENTOS);
		}
		anotar(correo, Evento.RECHAZADO, navegador, null, ahora);
		throw noAutorizado();
	}

	private boolean enTope(Instant ahora) {
		return repositorio.rechazosDesde(ahora.minus(MINUTO)) >= RECHAZOS_POR_MINUTO;
	}

	private void anotar(String correo, Evento evento, String navegador, UUID sesionId, Instant ahora) {
		repositorio.borrarAnterioresA(ahora.minus(CONSERVACION));
		repositorio.anotar(recortar(correo, LARGO_CORREO), evento, recortar(navegador, LARGO_NAVEGADOR), sesionId,
				ahora);
	}

	private static ErrorDeNegocio noAutorizado() {
		return new ErrorDeNegocio(403, NO_AUTORIZADO, List.of(CODIGO));
	}

	private static String normalizar(String email) {
		return Controles.normalizar(email);
	}

	private static String recortar(String texto, int largo) {
		return texto == null || texto.length() <= largo ? texto : texto.substring(0, largo);
	}

}
