package ar.com.scandalo.comun.seguridad;

import java.sql.Types;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.comun.negocio.NegocioActivo;

/** Los controles de cada solicitud, en una sola consulta (RNF-01, RNF-05). */
@Repository
public class RepositorioControles {

	private final JdbcClient jdbc;

	public RepositorioControles(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** @param negocioId null si la solicitud no nombra un negocio */
	public Controles leer(UUID usuarioId, String correo, UUID negocioId) {
		return jdbc.sql("""
				select exists (select 1 from public.usuarios where id = :usuario) as existe,
					exists (select 1 from public.usuarios where id = :usuario and email = :anonimo) as eliminada,
					exists (select 1 from public.desarrolladores_aut where email = :correo and activo) as desarrollador,
					m.rol, m.plan
				from (select 1) uno
				left join (
					select un.rol, n.plan
					from public.usuario_negocios un
					join public.negocios n on n.id = un.negocio_id
					where un.usuario_id = :usuario and un.negocio_id = :negocio
				) m on true""")
			.param("usuario", usuarioId)
			.param("anonimo", CuentasEliminadas.correoAnonimo(usuarioId))
			.param("correo", correo)
			.param("negocio", negocioId, Types.OTHER)
			.query((rs, i) -> new Controles(rs.getBoolean("existe"), rs.getBoolean("eliminada"),
					rs.getBoolean("desarrollador"),
					rs.getString("rol") == null ? null
							: new NegocioActivo(negocioId, usuarioId, Rol.valueOf(rs.getString("rol")),
									Plan.valueOf(rs.getString("plan")))))
			.single();
	}

}
