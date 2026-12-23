package ar.com.scandalo.pc.repositorio;

import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.pc.dominio.CategoriaPlato;

/** VENTAS: una fila por plato y día, con el total (IN-5). Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioVentas {

	/** Un plato en la pantalla de un día; {@code total} es 0 si no se anotó nada. */
	public record PlatoDelDia(UUID id, String nombre, CategoriaPlato categoria, boolean activo, boolean conReceta,
			int total) {
	}

	public record Venta(UUID id, int total) {
	}

	private final JdbcClient jdbc;

	public RepositorioVentas(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Por nombre: los vendidos ese día y, si {@code cargando}, también los activos. */
	public List<PlatoDelDia> delDia(UUID negocioId, LocalDate fecha, boolean cargando) {
		return jdbc.sql("""
				select p.id, p.nombre, p.categoria, p.activo, coalesce(v.cantidad, 0) as total,
				       exists (select 1 from public.plato_items i where i.plato_id = p.id) as con_receta
				from public.platos p
				left join public.ventas v on v.negocio_id = p.negocio_id and v.plato_id = p.id and v.fecha = :fecha
				where p.negocio_id = :negocio
				and (v.cantidad > 0 or :cargando and (p.activo or v.id is not null))
				order by %s, p.id""".formatted(sinAcentos("p.nombre")))
			.param("negocio", negocioId)
			.param("fecha", fecha)
			.param("cargando", cargando)
			.query((rs, n) -> new PlatoDelDia(rs.getObject("id", UUID.class), rs.getString("nombre"),
					CategoriaPlato.valueOf(rs.getString("categoria")), rs.getBoolean("activo"),
					rs.getBoolean("con_receta"), rs.getInt("total")))
			.list();
	}

	/** Lo anotado ese día, por plato. */
	public Map<UUID, Venta> anotadas(UUID negocioId, LocalDate fecha, Collection<UUID> platos) {
		Map<UUID, Venta> ventas = new HashMap<>();
		jdbc.sql("""
				select id, plato_id, cantidad from public.ventas
				where negocio_id = :negocio and fecha = :fecha and plato_id in (:platos)""")
			.param("negocio", negocioId)
			.param("fecha", fecha)
			.param("platos", platos)
			.query((RowCallbackHandler) rs -> ventas.put(rs.getObject("plato_id", UUID.class),
					new Venta(rs.getObject("id", UUID.class), rs.getInt("cantidad"))));
		return ventas;
	}

	/** Los insumos que usan hoy esos platos y los que descontaron sus ventas de ese día. */
	public List<UUID> insumos(UUID negocioId, LocalDate fecha, Collection<UUID> platos) {
		return jdbc.sql("""
				select i.ingrediente_id from public.plato_items i join public.platos p on p.id = i.plato_id
				where p.negocio_id = :negocio and p.id in (:platos)
				union select m.ingrediente_id from public.movimientos_stock m join public.ventas v on v.id = m.venta_id
				where v.negocio_id = :negocio and v.fecha = :fecha and v.plato_id in (:platos)""")
			.param("negocio", negocioId)
			.param("fecha", fecha)
			.param("platos", platos)
			.query(UUID.class)
			.list();
	}

	/** Lo que lleva movido cada venta, por insumo: negativo si descontó. */
	public Map<UUID, Map<UUID, BigDecimal>> movido(UUID negocioId, Collection<UUID> ventas) {
		Map<UUID, Map<UUID, BigDecimal>> movido = new HashMap<>();
		if (ventas.isEmpty()) {
			return movido;
		}
		jdbc.sql("""
				select venta_id, ingrediente_id, sum(cantidad) as cantidad from public.movimientos_stock
				where negocio_id = :negocio and venta_id in (:ventas) group by venta_id, ingrediente_id""")
			.param("negocio", negocioId)
			.param("ventas", ventas)
			.query((RowCallbackHandler) rs -> movido
				.computeIfAbsent(rs.getObject("venta_id", UUID.class), id -> new HashMap<>())
				.put(rs.getObject("ingrediente_id", UUID.class), rs.getBigDecimal("cantidad")));
		return movido;
	}

	/** Deja esos totales, por plato, y devuelve la venta de cada uno. */
	public Map<UUID, UUID> guardar(UUID negocioId, LocalDate fecha, Map<UUID, Integer> totales, UUID usuarioId) {
		List<Map.Entry<UUID, Integer>> filas = List.copyOf(totales.entrySet());
		Map<UUID, UUID> ventas = new HashMap<>();
		jdbc.sql("""
				insert into public.ventas (negocio_id, plato_id, fecha, cantidad, usuario_id)
				select :negocio, plato, :fecha, total, :usuario
				from unnest(cast(:platos as uuid[]), cast(:totales as integer[])) as t (plato, total)
				on conflict (negocio_id, plato_id, fecha) do update
				set cantidad = excluded.cantidad, usuario_id = excluded.usuario_id
				returning id, plato_id""")
			.param("negocio", negocioId)
			.param("fecha", fecha)
			.param("usuario", usuarioId)
			.param("platos", filas.stream().map(f -> f.getKey().toString()).toArray(String[]::new))
			.param("totales", filas.stream().map(f -> f.getValue().toString()).toArray(String[]::new))
			.query((RowCallbackHandler) rs -> ventas.put(rs.getObject("plato_id", UUID.class),
					rs.getObject("id", UUID.class)));
		return ventas;
	}

}
