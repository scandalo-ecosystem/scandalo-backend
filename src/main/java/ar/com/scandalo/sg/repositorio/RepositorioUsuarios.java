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
	public record Usuario(UUID id, String email, String nombre, String foto) {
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
		return jdbc.sql("select id, email, nombre, foto_url from public.usuarios where id = :id")
			.param("id", id)
			.query((rs, n) -> new Usuario(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("nombre"),
					rs.getString("foto_url")))
			.optional();
	}

	/**
	 * Crea el usuario que aceptó los documentos en su primer ingreso con Google. Si la fila viene de un
	 * registro con correo que nunca se verificó, la reemplaza con los datos de la persona.
	 */
	public void guardarConConsentimiento(UUID id, String email, String nombre, String foto, Instant consentimiento) {
		jdbc.sql("""
				insert into public.usuarios (id, email, nombre, foto_url, consentimiento_at)
				values (:id, :email, :nombre, :foto, :consentimiento)
				on conflict (id) do update
				set nombre = excluded.nombre, foto_url = excluded.foto_url,
				    consentimiento_at = excluded.consentimiento_at""")
			.param("id", id)
			.param("email", email)
			.param("nombre", nombre)
			.param("foto", foto)
			.param("consentimiento", Timestamp.from(consentimiento))
			.update();
	}

	/** Suma la foto de Google a quien no tenía. */
	public void completarFoto(UUID id, String foto) {
		jdbc.sql("update public.usuarios set foto_url = :foto where id = :id and foto_url is null")
			.param("foto", foto)
			.param("id", id)
			.update();
	}

	/** Borra la fila de una cuenta que nunca se usó; las claves foráneas impiden borrar otra. */
	public void borrarSinUso(UUID id) {
		jdbc.sql("delete from public.usuarios where id = :id").param("id", id).update();
	}

}
