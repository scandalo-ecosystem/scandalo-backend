package ar.com.scandalo.sg.repositorio;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;

/**
 * NEGOCIOS y USUARIO_NEGOCIOS. Toda lectura pasa por la membresía del usuario: un negocio ajeno no
 * aparece, igual que uno inexistente (CP-12.1).
 */
@Repository
public class RepositorioNegocios {

	/** Datos para crear un negocio; el CUIT ya viene normalizado o es null. */
	public record NuevoNegocio(String nombre, Rubro rubro, String cuit, Moneda moneda, Plan plan) {
	}

	/** Negocio visto por un usuario, con su rol en él. */
	public record NegocioDelUsuario(UUID id, String nombre, Rubro rubro, String cuit, Moneda moneda, Plan plan,
			Rol rol) {
	}

	private static final String SELECCION = """
			select n.id, n.nombre, n.tipo_rubro, n.cuit_rut, n.moneda_defecto, n.plan, un.rol
			from public.negocios n
			join public.usuario_negocios un on un.negocio_id = n.id
			where un.usuario_id = :usuario""";

	private final JdbcClient jdbc;

	public RepositorioNegocios(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Inserta el negocio y la membresía del Dueño; el servicio lo llama dentro de una transacción. */
	public UUID crearConDueno(UUID usuarioId, NuevoNegocio n) {
		UUID id = jdbc.sql("""
				insert into public.negocios (nombre, tipo_rubro, cuit_rut, moneda_defecto, plan)
				values (:nombre, :rubro, :cuit, :moneda, :plan)
				returning id""")
			.param("nombre", n.nombre())
			.param("rubro", n.rubro().name())
			.param("cuit", n.cuit())
			.param("moneda", n.moneda().name())
			.param("plan", n.plan().name())
			.query(UUID.class)
			.single();
		jdbc.sql("insert into public.usuario_negocios (usuario_id, negocio_id, rol) values (:usuario, :negocio, :rol)")
			.param("usuario", usuarioId)
			.param("negocio", id)
			.param("rol", Rol.DUENO.name())
			.update();
		return id;
	}

	/** Negocios del usuario, por orden de alta. */
	public List<NegocioDelUsuario> delUsuario(UUID usuarioId) {
		return jdbc.sql(SELECCION + " order by un.created_at, n.nombre")
			.param("usuario", usuarioId)
			.query(RepositorioNegocios::fila)
			.list();
	}

	/** El negocio solo si el usuario pertenece a él. */
	public Optional<NegocioDelUsuario> buscar(UUID usuarioId, UUID negocioId) {
		return jdbc.sql(SELECCION + " and n.id = :negocio")
			.param("usuario", usuarioId)
			.param("negocio", negocioId)
			.query(RepositorioNegocios::fila)
			.optional();
	}

	private static NegocioDelUsuario fila(ResultSet rs, int i) throws SQLException {
		return new NegocioDelUsuario(rs.getObject("id", UUID.class), rs.getString("nombre"),
				Rubro.valueOf(rs.getString("tipo_rubro")), rs.getString("cuit_rut"),
				Moneda.valueOf(rs.getString("moneda_defecto").strip()), Plan.valueOf(rs.getString("plan")),
				Rol.valueOf(rs.getString("rol")));
	}

}
