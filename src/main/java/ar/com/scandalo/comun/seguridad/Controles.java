package ar.com.scandalo.comun.seguridad;

import java.util.Locale;
import java.util.UUID;

import org.springframework.security.oauth2.jwt.Jwt;

import ar.com.scandalo.comun.negocio.NegocioActivo;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Lo que la base dice de quien hace la solicitud, leído una sola vez (RNF-01): la base está lejos y
 * cada consulta es un viaje. Vale solo para esa solicitud: si después se le quita el acceso, la
 * siguiente ya lo ve.
 *
 * @param existe tiene fila en USUARIOS
 * @param eliminada la cuenta se dio de baja (SG-7)
 * @param desarrollador su correo está en la lista de la versión de prueba
 * @param negocio el de la cabecera, con su rol y plan; null si no la hay o la persona no pertenece
 */
public record Controles(boolean existe, boolean eliminada, boolean desarrollador, NegocioActivo negocio) {

	private static final String ATRIBUTO = Controles.class.getName();

	/** Los de esta solicitud: el primer control que los pide hace la consulta. */
	public static Controles de(HttpServletRequest solicitud, Jwt jwt, RepositorioControles repositorio) {
		if (solicitud.getAttribute(ATRIBUTO) instanceof Controles leidos) {
			return leidos;
		}
		Controles controles = repositorio.leer(UUID.fromString(jwt.getSubject()),
				normalizar(jwt.getClaimAsString("email")), negocio(solicitud));
		solicitud.setAttribute(ATRIBUTO, controles);
		return controles;
	}

	/** Como se guardan los correos en la lista de desarrolladores. */
	public static String normalizar(String email) {
		return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
	}

	/** Negocio de la cabecera, o null si falta o no es un identificador. */
	public static UUID negocio(HttpServletRequest solicitud) {
		try {
			return UUID.fromString(solicitud.getHeader(NegocioActivo.CABECERA).strip());
		}
		catch (RuntimeException e) {
			return null;
		}
	}

}
