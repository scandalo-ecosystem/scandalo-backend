package ar.com.scandalo.comun.negocio;

import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;

/** Membresía del usuario en un negocio, con su rol y el plan del negocio (USUARIO_NEGOCIOS). */
@Repository
public class RepositorioMembresias {

	private final JdbcClient jdbc;

	public RepositorioMembresias(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<NegocioActivo> buscar(UUID usuarioId, UUID negocioId) {
		return jdbc.sql("""
				select un.rol, n.plan
				from public.usuario_negocios un
				join public.negocios n on n.id = un.negocio_id
				where un.usuario_id = :usuario and un.negocio_id = :negocio""")
			.param("usuario", usuarioId)
			.param("negocio", negocioId)
			.query((rs, i) -> new NegocioActivo(negocioId, usuarioId, Rol.valueOf(rs.getString("rol")),
					Plan.valueOf(rs.getString("plan"))))
			.optional();
	}

}
