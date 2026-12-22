package ar.com.scandalo.sg.repositorio;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Tabla USUARIOS. No tiene negocio_id: una persona puede pertenecer a varios negocios (Diseño,
 * USUARIO_NEGOCIOS).
 */
@Repository
public class RepositorioUsuarios {

	/** Datos del usuario que ve la web. */
	public record Usuario(UUID id, String email, String nombre) {
	}

	private final JdbcClient jdbc;

	public RepositorioUsuarios(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Busca el correo sin distinguir mayúsculas y minúsculas. */
	public boolean existeCorreo(String email) {
		return jdbc.sql("select exists (select 1 from public.usuarios where lower(email) = lower(:email))")
			.param("email", email)
			.query(Boolean.class)
			.single();
	}

	/**
	 * Inserta el usuario; si ya existe (reintento del registro o dos solicitudes simultáneas), no hace
	 * nada. Sin nombrar la restricción: dos altas a la vez también chocan en el correo.
	 */
	public void insertar(UUID id, String email, String nombre, Instant consentimiento) {
		jdbc.sql("""
				insert into public.usuarios (id, email, nombre, consentimiento_at)
				values (:id, :email, :nombre, :consentimiento)
				on conflict do nothing""")
			.param("id", id)
			.param("email", email)
			.param("nombre", nombre)
			.param("consentimiento", Timestamp.from(consentimiento))
			.update();
	}

	public Optional<Usuario> buscar(UUID id) {
		return jdbc.sql("select id, email, nombre from public.usuarios where id = :id")
			.param("id", id)
			.query((rs, n) -> new Usuario(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("nombre")))
			.optional();
	}

}
