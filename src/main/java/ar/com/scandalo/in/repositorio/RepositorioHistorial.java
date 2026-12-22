package ar.com.scandalo.in.repositorio;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.in.dominio.Comparacion;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.PuntoPrecio;
import ar.com.scandalo.in.dominio.RenglonHistorial;

/** Consultas de HISTORIAL_PRECIOS por negocio; los precios anulados no cuentan (IN-3, ID-5). */
@Repository
public class RepositorioHistorial {

	private static final String VIGENTES = """

			from public.historial_precios h
			join public.ingredientes i on i.id = h.ingrediente_id
			where i.negocio_id = :negocio and h.ingrediente_id = :id and not h.anulado""";

	private final JdbcClient jdbc;

	public RepositorioHistorial(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Renglones del más nuevo al más viejo, cada uno con el precio anterior y su proveedor. */
	public List<RenglonHistorial> renglones(UUID negocioId, UUID ingredienteId, int limite, long desde) {
		return jdbc.sql("""
				select h.fecha_registro, h.precio_unitario, h.origen, p.razon_social,
				       lag(h.precio_unitario) over (order by h.fecha_registro, h.id) as anterior
				from public.historial_precios h
				join public.ingredientes i on i.id = h.ingrediente_id
				left join public.comprobantes c on c.id = h.comprobante_id
				left join public.proveedores p on p.id = c.proveedor_id
				where i.negocio_id = :negocio and h.ingrediente_id = :id and not h.anulado
				order by h.fecha_registro desc, h.id desc
				limit :limite offset :desde""")
			.param("negocio", negocioId)
			.param("id", ingredienteId)
			.param("limite", limite)
			.param("desde", desde)
			.query((rs, i) -> new RenglonHistorial(instante(rs), rs.getBigDecimal("precio_unitario"),
					rs.getBigDecimal("anterior"), OrigenPrecio.valueOf(rs.getString("origen")),
					rs.getString("razon_social")))
			.list();
	}

	public int contar(UUID negocioId, UUID ingredienteId) {
		return jdbc.sql("select count(*)" + VIGENTES)
			.param("negocio", negocioId)
			.param("id", ingredienteId)
			.query(Integer.class)
			.single();
	}

	/** Los últimos precios, del más viejo al más nuevo, para el gráfico. */
	public List<PuntoPrecio> ultimos(UUID negocioId, UUID ingredienteId, int limite) {
		return jdbc
			.sql("select h.fecha_registro, h.precio_unitario" + VIGENTES
					+ " order by h.fecha_registro desc, h.id desc limit :limite")
			.param("negocio", negocioId)
			.param("id", ingredienteId)
			.param("limite", limite)
			.query(RepositorioHistorial::punto)
			.list()
			.reversed();
	}

	/**
	 * Precios de cada insumo desde {@code desde}, más el que regía en ese momento, por fecha. No incluye
	 * los insumos sin ningún precio nuevo en el período.
	 */
	public Map<UUID, List<PuntoPrecio>> evoluciones(UUID negocioId, Collection<UUID> ids, Instant desde) {
		Map<UUID, List<PuntoPrecio>> todas = new LinkedHashMap<>();
		if (ids.isEmpty()) {
			return todas;
		}
		jdbc.sql("""
				select i.id, h.fecha_registro, h.precio_unitario
				from public.ingredientes i
				cross join lateral (
				    (select v.id, v.fecha_registro, v.precio_unitario from public.historial_precios v
				     where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro < :desde
				     order by v.fecha_registro desc, v.id desc limit 1)
				    union all
				    select v.id, v.fecha_registro, v.precio_unitario from public.historial_precios v
				    where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro >= :desde) h
				where i.negocio_id = :negocio and i.id in (:ids)
				and exists (select 1 from public.historial_precios n
				            where n.ingrediente_id = i.id and not n.anulado and n.fecha_registro >= :desde)
				order by h.fecha_registro, h.id""")
			.param("negocio", negocioId)
			.param("ids", ids)
			.param("desde", desde.atOffset(ZoneOffset.UTC))
			.query(rs -> {
				todas.computeIfAbsent(rs.getObject("id", UUID.class), id -> new ArrayList<>())
					.add(punto(rs, 0));
			});
		return todas;
	}

	/** Precio actual de cada insumo contra el que regía en {@code desde} o, si no había, el primero posterior. */
	public List<Comparacion> comparaciones(UUID negocioId, String buscar, Categoria categoria, Instant desde) {
		return jdbc
			.sql("""
					select i.id, i.nombre, i.categoria, coalesce(antes.precio, primero.precio) as referencia,
					       ultimo.precio as actual
					from public.ingredientes i
					left join lateral (select v.precio_unitario as precio from public.historial_precios v
					    where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro < :desde
					    order by v.fecha_registro desc, v.id desc limit 1) antes on true
					left join lateral (select v.precio_unitario as precio from public.historial_precios v
					    where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro >= :desde
					    order by v.fecha_registro, v.id limit 1) primero on true
					left join lateral (select v.precio_unitario as precio from public.historial_precios v
					    where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro >= :desde
					    order by v.fecha_registro desc, v.id desc limit 1) ultimo on true
					where i.negocio_id = :negocio"""
					+ RepositorioIngredientes.FILTRO)
			.param("negocio", negocioId)
			.param("buscar", buscar)
			.param("categoria", categoria == null ? null : categoria.name())
			.param("desde", desde.atOffset(ZoneOffset.UTC))
			.query((rs, i) -> new Comparacion(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Categoria.valueOf(rs.getString("categoria")), rs.getBigDecimal("referencia"),
					rs.getBigDecimal("actual")))
			.list();
	}

	private static PuntoPrecio punto(ResultSet rs, int i) throws SQLException {
		return new PuntoPrecio(instante(rs), rs.getBigDecimal("precio_unitario"));
	}

	private static Instant instante(ResultSet rs) throws SQLException {
		return rs.getObject("fecha_registro", OffsetDateTime.class).toInstant();
	}

}
