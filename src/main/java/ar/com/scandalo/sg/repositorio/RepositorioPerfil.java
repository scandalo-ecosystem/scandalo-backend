package ar.com.scandalo.sg.repositorio;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.comun.seguridad.CuentasEliminadas;

/**
 * Datos personales y baja de la cuenta (SG-7). Todo se filtra por el usuario del token; no usa
 * negocio_id porque el perfil vale para todos sus negocios.
 */
@Repository
public class RepositorioPerfil {

	public static final String NOMBRE_ANONIMO = "Cuenta eliminada";

	public record DatosUsuario(String nombre, String email, String fotoUrl, Instant alta, Instant consentimiento,
			boolean recibeResumen) {
	}

	private final JdbcClient jdbc;

	public RepositorioPerfil(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public DatosUsuario buscar(UUID usuarioId) {
		return jdbc.sql("""
				select nombre, email, foto_url, created_at, consentimiento_at, recibe_resumen
				from public.usuarios where id = :id""")
			.param("id", usuarioId)
			.query((rs, n) -> new DatosUsuario(rs.getString("nombre"), rs.getString("email"), rs.getString("foto_url"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant(),
					rs.getObject("consentimiento_at", OffsetDateTime.class).toInstant(), rs.getBoolean("recibe_resumen")))
			.single();
	}

	public void cambiarNombre(UUID usuarioId, String nombre) {
		jdbc.sql("update public.usuarios set nombre = :nombre where id = :id")
			.param("nombre", nombre)
			.param("id", usuarioId)
			.update();
	}

	public void cambiarResumen(UUID usuarioId, boolean recibe) {
		jdbc.sql("update public.usuarios set recibe_resumen = :recibe where id = :id")
			.param("recibe", recibe)
			.param("id", usuarioId)
			.update();
	}

	/** Nombres de los negocios en los que es el único Dueño, por orden de alta. */
	public List<String> negociosComoUnicoDueno(UUID usuarioId) {
		return jdbc.sql("""
				select n.nombre
				from public.usuario_negocios un
				join public.negocios n on n.id = un.negocio_id
				where un.usuario_id = :id and un.rol = 'DUENO'
				  and not exists (select 1 from public.usuario_negocios o
				                  where o.negocio_id = un.negocio_id and o.rol = 'DUENO' and o.usuario_id <> :id)
				order by un.created_at, n.nombre""").param("id", usuarioId).query(String.class).list();
	}

	/**
	 * Bloquea las membresías de Dueño de sus negocios hasta el final de la transacción, para que dos
	 * Dueños que se dan de baja a la vez no dejen un negocio sin ninguno.
	 */
	public void bloquearDuenos(UUID usuarioId) {
		jdbc.sql("""
				select id from public.usuario_negocios
				where rol = 'DUENO' and negocio_id in (
				    select negocio_id from public.usuario_negocios where usuario_id = :id and rol = 'DUENO')
				order by id for update""").param("id", usuarioId).query(UUID.class).list();
	}

	/** Quita accesos, invitaciones e intentos de ingreso y deja la fila sin datos personales. */
	public void anonimizar(UUID usuarioId, String email) {
		jdbc.sql("delete from public.usuario_negocios where usuario_id = :id").param("id", usuarioId).update();
		jdbc.sql("delete from public.invitaciones where lower(email) = lower(:email)").param("email", email).update();
		jdbc.sql("delete from public.intentos_ingreso where email = lower(:email)").param("email", email).update();
		jdbc.sql("""
				update public.usuarios
				set nombre = :nombre, email = :email, foto_url = null, recibe_resumen = false
				where id = :id""")
			.param("nombre", NOMBRE_ANONIMO)
			.param("email", CuentasEliminadas.correoAnonimo(usuarioId))
			.param("id", usuarioId)
			.update();
	}

}
