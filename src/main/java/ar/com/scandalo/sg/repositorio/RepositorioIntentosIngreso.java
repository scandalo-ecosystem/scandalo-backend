package ar.com.scandalo.sg.repositorio;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.sg.dominio.RegistroIntentos;

/**
 * Tabla técnica INTENTOS_INGRESO (SG-3.1), por correo y sin negocio. Se usa dentro de una
 * transacción: {@link #bloquearFila} toma la fila con FOR UPDATE para que dos intentos simultáneos del
 * mismo correo no se pisen.
 */
@Repository
public class RepositorioIntentosIngreso {

	private final JdbcClient jdbc;

	public RepositorioIntentosIngreso(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Crea la fila si falta y la devuelve bloqueada hasta el final de la transacción. */
	public RegistroIntentos bloquearFila(String email) {
		jdbc.sql("insert into public.intentos_ingreso (email) values (:email) on conflict (email) do nothing")
			.param("email", email)
			.update();
		return jdbc.sql("""
				select intentos_fallidos, bloqueado_hasta from public.intentos_ingreso
				where email = :email for update""")
			.param("email", email)
			.query((rs, n) -> {
				OffsetDateTime hasta = rs.getObject("bloqueado_hasta", OffsetDateTime.class);
				return new RegistroIntentos(rs.getInt("intentos_fallidos"), hasta == null ? null : hasta.toInstant());
			})
			.single();
	}

	public void guardar(String email, RegistroIntentos registro, Instant ahora) {
		jdbc.sql("""
				update public.intentos_ingreso
				set intentos_fallidos = :fallidos, bloqueado_hasta = :hasta, ultimo_intento_at = :ahora
				where email = :email""")
			.param("fallidos", registro.intentosFallidos())
			.param("hasta", registro.bloqueadoHasta() == null ? null : Timestamp.from(registro.bloqueadoHasta()))
			.param("ahora", Timestamp.from(ahora))
			.param("email", email)
			.update();
	}

	/** Borra los intentos y el bloqueo del correo, por ejemplo al recuperar la contraseña. */
	public void reiniciar(String email) {
		jdbc.sql("delete from public.intentos_ingreso where email = :email").param("email", email).update();
	}

}
