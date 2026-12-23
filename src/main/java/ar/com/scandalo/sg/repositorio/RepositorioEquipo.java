package ar.com.scandalo.sg.repositorio;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.dominio.Rol;

/** Personas de un negocio y sus invitaciones (SG-6). Todo se filtra por negocio_id, salvo la búsqueda por enlace. */
@Repository
public class RepositorioEquipo {

	public record Persona(UUID id, String nombre, String email, Rol rol) {
	}

	/** Invitación sin aceptar ni cancelar; puede estar vencida. */
	public record Invitacion(UUID id, UUID negocioId, String email, Rol rol, Instant vence) {
	}

	public record DatosDelNegocio(String nombre, Plan plan) {
	}

	private static final String INVITACION = "select id, negocio_id, email, rol, vence_at from public.invitaciones where estado = 'PENDIENTE' ";

	private final JdbcClient jdbc;

	public RepositorioEquipo(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Frena los otros cambios del equipo hasta el final de la transacción, para contar lugares y Dueños sin que
	 * cambien. También toma a los Dueños, que es lo que bloquea la baja de una cuenta. Vacío si lo eliminaron.
	 */
	public Optional<DatosDelNegocio> bloquear(UUID negocio) {
		Optional<DatosDelNegocio> d = jdbc.sql("select nombre, plan from public.negocios where id = :n for no key update")
			.param("n", negocio)
			.query((rs, i) -> new DatosDelNegocio(rs.getString("nombre"), Plan.valueOf(rs.getString("plan"))))
			.optional();
		jdbc.sql("select id from public.usuario_negocios where negocio_id = :n and rol = 'DUENO' order by id for update")
			.param("n", negocio)
			.query(UUID.class)
			.list();
		return d;
	}

	/** Como {@link #bloquear}, y vacío si a esta altura esa persona ya no es Dueña. */
	public Optional<DatosDelNegocio> bloquearComoDueno(UUID negocio, UUID usuario) {
		return bloquear(negocio)
			.filter(d -> personas(negocio).stream().anyMatch(p -> p.id().equals(usuario) && p.rol() == Rol.DUENO));
	}

	public DatosDelNegocio negocio(UUID negocio) {
		return jdbc.sql("select nombre, plan from public.negocios where id = :n")
			.param("n", negocio)
			.query((rs, i) -> new DatosDelNegocio(rs.getString("nombre"), Plan.valueOf(rs.getString("plan"))))
			.single();
	}

	/** Primero los Dueños y después por orden de llegada. */
	public List<Persona> personas(UUID negocio) {
		return jdbc.sql("""
				select u.id, u.nombre, u.email, un.rol
				from public.usuario_negocios un join public.usuarios u on u.id = un.usuario_id
				where un.negocio_id = :n
				order by un.rol <> 'DUENO', un.created_at, u.id""")
			.param("n", negocio)
			.query((rs, i) -> new Persona(rs.getObject("id", UUID.class), rs.getString("nombre"), rs.getString("email"),
					Rol.valueOf(rs.getString("rol"))))
			.list();
	}

	public void sumar(UUID negocio, UUID usuario, Rol rol) {
		jdbc.sql("insert into public.usuario_negocios (usuario_id, negocio_id, rol) values (:u, :n, :rol)")
			.param("u", usuario)
			.param("n", negocio)
			.param("rol", rol.name())
			.update();
	}

	public void cambiarRol(UUID negocio, UUID usuario, Rol rol) {
		jdbc.sql("update public.usuario_negocios set rol = :rol where negocio_id = :n and usuario_id = :u")
			.param("rol", rol.name())
			.param("n", negocio)
			.param("u", usuario)
			.update();
	}

	public void quitar(UUID negocio, UUID usuario) {
		jdbc.sql("delete from public.usuario_negocios where negocio_id = :n and usuario_id = :u")
			.param("n", negocio)
			.param("u", usuario)
			.update();
	}

	public List<Invitacion> invitaciones(UUID negocio) {
		return jdbc.sql(INVITACION + "and negocio_id = :n order by created_at, id")
			.param("n", negocio)
			.query(RepositorioEquipo::invitacion)
			.list();
	}

	public Optional<Invitacion> porHuella(String huella) {
		return jdbc.sql(INVITACION + "and token = :token")
			.param("token", huella)
			.query(RepositorioEquipo::invitacion)
			.optional();
	}

	public void invitar(UUID negocio, String email, Rol rol, String huella, Instant vence, UUID invitadoPor) {
		jdbc.sql("""
				insert into public.invitaciones (negocio_id, email, rol, token, vence_at, invitado_por)
				values (:n, :email, :rol, :token, :vence, :por)""")
			.param("n", negocio)
			.param("email", email)
			.param("rol", rol.name())
			.param("token", huella)
			.param("vence", fecha(vence))
			.param("por", invitadoPor)
			.update();
	}

	/** El enlace anterior deja de servir. */
	public void renovar(UUID invitacion, String huella, Instant vence) {
		jdbc.sql("update public.invitaciones set token = :token, vence_at = :vence where id = :id")
			.param("token", huella)
			.param("vence", fecha(vence))
			.param("id", invitacion)
			.update();
	}

	public void cambiarRolOfrecido(UUID invitacion, Rol rol) {
		jdbc.sql("update public.invitaciones set rol = :rol where id = :id")
			.param("rol", rol.name())
			.param("id", invitacion)
			.update();
	}

	/** ACEPTADA, VENCIDA o CANCELADA: en los tres casos deja de servir. */
	public void cerrar(UUID invitacion, String estado) {
		jdbc.sql("update public.invitaciones set estado = :estado where id = :id")
			.param("estado", estado)
			.param("id", invitacion)
			.update();
	}

	private static OffsetDateTime fecha(Instant instante) {
		return instante.atOffset(ZoneOffset.UTC);
	}

	private static Invitacion invitacion(ResultSet rs, int i) throws SQLException {
		return new Invitacion(rs.getObject("id", UUID.class), rs.getObject("negocio_id", UUID.class),
				rs.getString("email"), Rol.valueOf(rs.getString("rol")),
				rs.getObject("vence_at", OffsetDateTime.class).toInstant());
	}

}
