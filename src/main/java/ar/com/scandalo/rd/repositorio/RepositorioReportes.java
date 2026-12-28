package ar.com.scandalo.rd.repositorio;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.rd.dominio.CambioDeInsumo;
import ar.com.scandalo.rd.dominio.CambioDePlato;
import ar.com.scandalo.rd.dominio.ComprasDeProveedor.Renglon;
import ar.com.scandalo.rd.dominio.Periodo;
import ar.com.scandalo.rd.dominio.PrecioRegistrado;

/** Lecturas de los reportes (RD-2, RD-3). Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioReportes {

	/** Costo y margen que rigen desde esa fecha; {@code margen} es null sin precio de carta. */
	public record CostoRegistrado(Instant fecha, BigDecimal costo, BigDecimal margen) {
	}

	public record Facturado(UUID id, String nombre, int facturas, BigDecimal monto) {
	}

	private static final String FACTURAS = """
			c.negocio_id = :negocio and c.estado = 'CONFIRMADO' and c.tipo = 'FACTURA'
			and (cast(:proveedor as uuid) is null or c.proveedor_id = :proveedor)""";

	private static final String RENGLON = """
			c.proveedor_id, c.id as comprobante_id, c.fecha_emision, c.confirmado_at, ci.id as item_id,
			i.id as insumo_id, i.nombre, i.unidad_medida, ci.cantidad, ci.unidad, ci.precio_unitario, ci.subtotal
			from public.comprobantes c join public.comprobante_items ci on ci.comprobante_id = c.id
			join public.ingredientes i on i.id = ci.ingrediente_id""";

	private final JdbcClient jdbc;

	public RepositorioReportes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Los que tuvieron costo antes de {@code fin}: el que regía al comienzo o el primero, y el último. */
	public List<CambioDePlato> platos(UUID negocioId, Instant comienzo, Instant fin) {
		return jdbc.sql("""
				select p.id, p.nombre, p.activo, n.fecha_registro as desde,
				       coalesce(a.costo_porcion, n.costo_porcion) as costo_inicial, u.costo_porcion as costo_final,
				       case when a.id is null then n.margen_real_pct else a.margen_real_pct end as margen_inicial,
				       u.margen_real_pct as margen_final
				from public.platos p
				join lateral (select h.* from public.historial_costos_plato h
				    where h.plato_id = p.id and h.fecha_registro < :fin
				    order by h.fecha_registro desc, h.id desc limit 1) u on true
				left join lateral (select h.* from public.historial_costos_plato h
				    where h.plato_id = p.id and h.fecha_registro < :comienzo
				    order by h.fecha_registro desc, h.id desc limit 1) a on true
				left join lateral (select h.* from public.historial_costos_plato h
				    where a.id is null and h.plato_id = p.id and h.fecha_registro < :fin
				    order by h.fecha_registro, h.id limit 1) n on true
				where p.negocio_id = :negocio""")
			.param("negocio", negocioId)
			.param("comienzo", comienzo.atOffset(ZoneOffset.UTC))
			.param("fin", fin.atOffset(ZoneOffset.UTC))
			.query((rs, n) -> new CambioDePlato(rs.getObject("id", UUID.class), rs.getString("nombre"),
					rs.getBoolean("activo"), instante(rs, "desde"), rs.getBigDecimal("costo_inicial"),
					rs.getBigDecimal("costo_final"), rs.getBigDecimal("margen_inicial"),
					rs.getBigDecimal("margen_final")))
			.list();
	}

	/** Igual que {@link #platos}, con los precios que no se anularon. */
	public List<CambioDeInsumo> insumos(UUID negocioId, Instant comienzo, Instant fin) {
		return jdbc.sql("""
				select i.id, i.nombre, i.unidad_medida, n.fecha_registro as desde,
				       coalesce(a.precio_unitario, n.precio_unitario) as inicial, u.precio_unitario as ultimo
				from public.ingredientes i
				join lateral (select h.* from public.historial_precios h
				    where h.ingrediente_id = i.id and not h.anulado and h.fecha_registro < :fin
				    order by h.fecha_registro desc, h.id desc limit 1) u on true
				left join lateral (select h.* from public.historial_precios h
				    where h.ingrediente_id = i.id and not h.anulado and h.fecha_registro < :comienzo
				    order by h.fecha_registro desc, h.id desc limit 1) a on true
				left join lateral (select h.* from public.historial_precios h
				    where a.id is null and h.ingrediente_id = i.id and not h.anulado and h.fecha_registro < :fin
				    order by h.fecha_registro, h.id limit 1) n on true
				where i.negocio_id = :negocio""")
			.param("negocio", negocioId)
			.param("comienzo", comienzo.atOffset(ZoneOffset.UTC))
			.param("fin", fin.atOffset(ZoneOffset.UTC))
			.query((rs, n) -> new CambioDeInsumo(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), instante(rs, "desde"), rs.getBigDecimal("inicial"),
					rs.getBigDecimal("ultimo")))
			.list();
	}

	/** De cada plato, el que regía al comienzo, si había, y los que siguieron; {@code platoId} null trae todos. */
	public Map<UUID, List<CostoRegistrado>> costos(UUID negocioId, UUID platoId, Instant comienzo, Instant fin) {
		return jdbc.sql("""
				select p.id, h.fecha_registro, h.costo_porcion, h.margen_real_pct
				from public.platos p
				cross join lateral (select coalesce(max(v.fecha_registro), :comienzo) as fecha
				    from public.historial_costos_plato v
				    where v.plato_id = p.id and v.fecha_registro < :comienzo) desde
				join public.historial_costos_plato h on h.plato_id = p.id
				    and h.fecha_registro >= desde.fecha and h.fecha_registro < :fin
				where p.negocio_id = :negocio and (cast(:id as uuid) is null or p.id = :id)
				order by h.fecha_registro, h.id""")
			.param("negocio", negocioId)
			.param("id", platoId)
			.param("comienzo", comienzo.atOffset(ZoneOffset.UTC))
			.param("fin", fin.atOffset(ZoneOffset.UTC))
			.query(porId(rs -> new CostoRegistrado(instante(rs, "fecha_registro"), rs.getBigDecimal("costo_porcion"),
					rs.getBigDecimal("margen_real_pct"))));
	}

	/** Igual que {@link #costos}, con los precios que no se anularon. */
	public Map<UUID, List<PrecioRegistrado>> precios(UUID negocioId, UUID insumoId, Instant comienzo, Instant fin) {
		return jdbc.sql("""
				select i.id, h.fecha_registro, h.precio_unitario
				from public.ingredientes i
				cross join lateral (select coalesce(max(v.fecha_registro), :comienzo) as fecha
				    from public.historial_precios v
				    where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro < :comienzo) desde
				join public.historial_precios h on h.ingrediente_id = i.id and not h.anulado
				    and h.fecha_registro >= desde.fecha and h.fecha_registro < :fin
				where i.negocio_id = :negocio and (cast(:id as uuid) is null or i.id = :id)
				order by h.fecha_registro, h.id""")
			.param("negocio", negocioId)
			.param("id", insumoId)
			.param("comienzo", comienzo.atOffset(ZoneOffset.UTC))
			.param("fin", fin.atOffset(ZoneOffset.UTC))
			.query(porId(rs -> new PrecioRegistrado(instante(rs, "fecha_registro"),
					rs.getBigDecimal("precio_unitario"))));
	}

	/** Facturas confirmadas por fecha de emisión, de mayor a menor monto; {@code proveedorId} null trae todos. */
	public List<Facturado> facturado(UUID negocioId, UUID proveedorId, Periodo periodo) {
		return jdbc.sql("""
				select p.id, p.razon_social, count(*) as facturas, sum(c.monto_total) as monto
				from public.comprobantes c join public.proveedores p on p.id = c.proveedor_id
				where %s and c.fecha_emision between :desde and :hasta
				group by p.id, p.razon_social order by monto desc, lower(p.razon_social), p.id""".formatted(FACTURAS))
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("desde", periodo.desde())
			.param("hasta", periodo.hasta())
			.query((rs, n) -> new Facturado(rs.getObject("id", UUID.class), rs.getString("razon_social"),
					rs.getInt("facturas"), rs.getBigDecimal("monto")))
			.list();
	}

	/**
	 * Los renglones vinculados de esas facturas y, de cada proveedor e insumo, el de la última anterior al período;
	 * por fecha de emisión.
	 */
	public List<Renglon> renglones(UUID negocioId, UUID proveedorId, Periodo periodo) {
		return jdbc.sql("""
				select true as en_periodo, %1$s
				where %2$s and not ci.excluido and c.fecha_emision between :desde and :hasta
				union all
				select * from (select distinct on (c.proveedor_id, i.id) false, %1$s
				    where %2$s and not ci.excluido and c.fecha_emision < :desde
				    and ci.precio_unitario is not null
				    order by c.proveedor_id, i.id, c.fecha_emision desc, c.confirmado_at desc, ci.id desc) anterior
				order by fecha_emision, confirmado_at, item_id""".formatted(RENGLON, FACTURAS))
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("desde", periodo.desde())
			.param("hasta", periodo.hasta())
			.query((rs, n) -> new Renglon(rs.getObject("proveedor_id", UUID.class),
					rs.getObject("comprobante_id", UUID.class), rs.getBoolean("en_periodo"),
					rs.getObject("insumo_id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("cantidad"),
					rs.getString("unidad") == null ? null : Unidad.valueOf(rs.getString("unidad")),
					rs.getBigDecimal("precio_unitario"), rs.getBigDecimal("subtotal")))
			.list();
	}

	public Optional<String> nombreDePlato(UUID negocioId, UUID id) {
		return nombre("select nombre from public.platos where negocio_id = :negocio and id = :id", negocioId, id);
	}

	public Optional<String> nombreDeInsumo(UUID negocioId, UUID id) {
		return nombre("select nombre from public.ingredientes where negocio_id = :negocio and id = :id", negocioId, id);
	}

	public Optional<String> nombreDeProveedor(UUID negocioId, UUID id) {
		return nombre("select razon_social from public.proveedores where negocio_id = :negocio and id = :id", negocioId,
				id);
	}

	private Optional<String> nombre(String consulta, UUID negocioId, UUID id) {
		return jdbc.sql(consulta).param("negocio", negocioId).param("id", id).query(String.class).optional();
	}

	private interface Lector<T> {

		T leer(ResultSet rs) throws SQLException;

	}

	private static <T> ResultSetExtractor<Map<UUID, List<T>>> porId(Lector<T> lector) {
		return rs -> {
			Map<UUID, List<T>> grupos = new LinkedHashMap<>();
			while (rs.next()) {
				grupos.computeIfAbsent(rs.getObject("id", UUID.class), id -> new ArrayList<>()).add(lector.leer(rs));
			}
			return grupos;
		};
	}

	private static Instant instante(ResultSet rs, String columna) throws SQLException {
		OffsetDateTime fecha = rs.getObject(columna, OffsetDateTime.class);
		return fecha == null ? null : fecha.toInstant();
	}

}
