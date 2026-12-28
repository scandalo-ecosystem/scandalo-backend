package ar.com.scandalo.comun.seguridad;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Repository;

/**
 * Aceptación expresa de los documentos legales (SG-1, RNF-06). El registro con correo y la pantalla
 * que sigue a Google la guardan en los metadatos de la cuenta con {@link #CLAVE}.
 */
@Repository
public class Consentimientos {

	/** Detalle del 403: la web lleva a la pantalla de aceptación. */
	public static final String FALTA = "falta_consentimiento";

	public static final String MENSAJE = "Para usar Scandalo tenés que aceptar los Términos y Condiciones y la Política de Privacidad.";

	public static final String CLAVE = "consentimiento_at";

	private final JdbcClient jdbc;

	public Consentimientos(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Falta si no consta en la cuenta y además no hay usuario, o el usuario lo creó un registro con
	 * correo que nunca se verificó: al entrar con Google, Supabase quita esa forma de ingreso y la
	 * aceptación guardada es de quien hizo aquel registro, no de la persona dueña del correo.
	 */
	public boolean pendiente(Jwt jwt) {
		return pendiente(jwt, () -> jdbc.sql("select exists (select 1 from public.usuarios where id = :id)")
			.param("id", UUID.fromString(jwt.getSubject()))
			.query(Boolean.class)
			.single());
	}

	/** @param existe si la persona ya tiene fila en USUARIOS */
	static boolean pendiente(Jwt jwt, BooleanSupplier existe) {
		Map<String, Object> metadatos = jwt.getClaimAsMap("user_metadata");
		if (metadatos != null && metadatos.get(CLAVE) instanceof String) {
			return false;
		}
		return soloGoogle(jwt) || !existe.getAsBoolean();
	}

	/** Formas de ingreso de la cuenta («email», «google»); la persona no las puede modificar. */
	public static List<String> formasDeIngreso(Jwt jwt) {
		Map<String, Object> app = jwt.getClaimAsMap("app_metadata");
		return app != null && app.get("providers") instanceof List<?> l ? l.stream().map(String::valueOf).toList()
				: List.of();
	}

	private static boolean soloGoogle(Jwt jwt) {
		List<String> formas = formasDeIngreso(jwt);
		return formas.contains("google") && !formas.contains("email");
	}

}
