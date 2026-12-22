package ar.com.scandalo.comun.seguridad;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Cuentas dadas de baja (SG-7). La fila de USUARIOS queda anónima para conservar los registros de los
 * negocios; su correo pasa a {@link #correoAnonimo}, que también sirve para reconocer la baja.
 */
@Repository
public class CuentasEliminadas {

	private final JdbcClient jdbc;

	public CuentasEliminadas(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Dirección que no puede existir: el dominio .invalid está reservado (RFC 2606). */
	public static String correoAnonimo(UUID id) {
		return "eliminada-" + id + "@cuenta.invalid";
	}

	public boolean eliminada(UUID id) {
		return jdbc.sql("select exists (select 1 from public.usuarios where id = :id and email = :email)")
			.param("id", id)
			.param("email", correoAnonimo(id))
			.query(Boolean.class)
			.single();
	}

}
