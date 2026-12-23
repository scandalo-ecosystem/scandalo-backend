package ar.com.scandalo.an.repositorio;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.an.dominio.Resumen.Renglon;
import ar.com.scandalo.an.dominio.TipoAlerta;
import ar.com.scandalo.comun.dominio.Rol;

/** A quién le falta el resumen de hoy y qué le toca. Recorre todos los negocios, cada uno con sus miembros (AN-3). */
@Repository
public class RepositorioResumen {

	/** {@code desde} es hasta dónde llegó su resumen anterior; null si nunca tuvo uno. */
	public record Destinatario(UUID id, String email, String nombre, Instant desde) {
	}

	/** Quien se registró después de la hora del resumen empieza mañana. */
	private static final String LE_FALTA = " u.recibe_resumen and coalesce(u.resumen_enviado_at, u.created_at) < :hora ";

	private final JdbcClient jdbc;

	public RepositorioResumen(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Primero los que hace más que no reciben uno. */
	public List<UUID> pendientes(Instant hora) {
		return jdbc.sql("select u.id from public.usuarios u where" + LE_FALTA + """
				and exists (select 1 from public.usuario_negocios m join public.negocios n on n.id = m.negocio_id
				    where m.usuario_id = u.id and m.rol in ('DUENO', 'ENCARGADO') and n.resumen_diario)
				order by u.resumen_enviado_at nulls first, u.id""")
			.param("hora", fecha(hora))
			.query(UUID.class)
			.list();
	}

	/** Lo reserva hasta que termine la transacción; vacío si otro servidor lo tiene o ya le mandó. */
	public Optional<Destinatario> tomar(UUID usuarioId, Instant hora) {
		return jdbc.sql("select u.id, u.email, u.nombre, u.resumen_enviado_at from public.usuarios u where" + LE_FALTA
				+ "and u.id = :id for no key update skip locked")
			.param("id", usuarioId)
			.param("hora", fecha(hora))
			.query((rs, n) -> {
				OffsetDateTime desde = rs.getObject("resumen_enviado_at", OffsetDateTime.class);
				return new Destinatario(rs.getObject("id", UUID.class), rs.getString("email"), rs.getString("nombre"),
						desde == null ? null : desde.toInstant());
			})
			.optional();
	}

	/** Críticas sin resolver de sus negocios con el resumen activo, solo de los tipos que ve su rol (AN-5). */
	public List<Renglon> criticas(UUID usuarioId, Instant desde, Instant hasta) {
		return jdbc.sql("""
				select n.nombre, m.rol, a.tipo_alerta, a.titulo
				from public.usuario_negocios m join public.negocios n on n.id = m.negocio_id
				join public.alertas a on a.negocio_id = n.id
				where m.usuario_id = :usuario and m.rol in ('DUENO', 'ENCARGADO') and n.resumen_diario
				and a.nivel_severidad = 'CRITICAL' and not a.resuelta and a.created_at > :desde and a.created_at <= :hasta
				order by n.nombre, n.id, a.created_at desc, a.id""")
			.param("usuario", usuarioId)
			.param("desde", fecha(desde))
			.param("hasta", fecha(hasta))
			.query((rs, n) -> TipoAlerta.valueOf(rs.getString("tipo_alerta"))
				.visiblePara(Rol.valueOf(rs.getString("rol")))
						? Optional.of(new Renglon(rs.getString("nombre"), rs.getString("titulo")))
						: Optional.<Renglon>empty())
			.list()
			.stream()
			.flatMap(Optional::stream)
			.toList();
	}

	public void anotar(UUID usuarioId, Instant hasta) {
		jdbc.sql("update public.usuarios set resumen_enviado_at = :hasta where id = :id")
			.param("id", usuarioId)
			.param("hasta", fecha(hasta))
			.update();
	}

	private static OffsetDateTime fecha(Instant instante) {
		return instante.atOffset(ZoneOffset.UTC);
	}

}
