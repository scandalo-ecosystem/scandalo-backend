package ar.com.scandalo.sg.repositorio;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Tablas técnicas DESARROLLADORES_AUT y LOG_DESARROLLADORES, sin negocio (acceso-desarrolladores). */
@Repository
public class RepositorioDesarrolladores {

	public enum Evento {

		PASO, RECHAZADO, INGRESO, SOLICITUD_RECHAZADA

	}

	private final JdbcClient jdbc;

	public RepositorioDesarrolladores(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public boolean autorizado(String email) {
		return jdbc.sql("select exists (select 1 from public.desarrolladores_aut where email = :email and activo)")
			.param("email", email)
			.query(Boolean.class)
			.single();
	}

	public int rechazosDesde(Instant desde) {
		return jdbc.sql("""
				select count(*) from public.log_desarrolladores
				where evento in ('RECHAZADO', 'SOLICITUD_RECHAZADA') and created_at > :desde""")
			.param("desde", Timestamp.from(desde))
			.query(Integer.class)
			.single();
	}

	public boolean pasoDesde(String email, Instant desde) {
		return jdbc.sql("""
				select exists (select 1 from public.log_desarrolladores
				where email = :email and evento = 'PASO' and created_at > :desde)""")
			.param("email", email)
			.param("desde", Timestamp.from(desde))
			.query(Boolean.class)
			.single();
	}

	/** Una sesión ya anotada no se repite. */
	public void anotar(String email, Evento evento, String navegador, UUID sesionId, Instant ahora) {
		jdbc.sql("""
				insert into public.log_desarrolladores (email, evento, navegador, sesion_id, created_at)
				values (:email, :evento, :navegador, :sesion, :ahora) on conflict (sesion_id) do nothing""")
			.param("email", email)
			.param("evento", evento.name())
			.param("navegador", navegador)
			.param("sesion", sesionId)
			.param("ahora", Timestamp.from(ahora))
			.update();
	}

	public void borrarAnterioresA(Instant limite) {
		jdbc.sql("delete from public.log_desarrolladores where created_at < :limite")
			.param("limite", Timestamp.from(limite))
			.update();
	}

}
