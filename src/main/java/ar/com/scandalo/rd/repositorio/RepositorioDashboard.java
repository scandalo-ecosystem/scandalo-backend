package ar.com.scandalo.rd.repositorio;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.rd.dominio.Indicadores.PlatoAnalizado;
import ar.com.scandalo.rd.dominio.PrecioRegistrado;
import ar.com.scandalo.rd.dominio.PreciosDeInsumo;

/** Lecturas del dashboard que no tiene otro módulo. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioDashboard {

	/** Qué cargó el negocio y desde qué aumento avisa, en porcentaje. */
	public record Situacion(boolean conInsumos, boolean conPlatos, BigDecimal umbral) {
	}

	private final JdbcClient jdbc;

	public RepositorioDashboard(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Situacion situacion(UUID negocioId) {
		return jdbc.sql("""
				select exists (select 1 from public.ingredientes i where i.negocio_id = n.id),
				    exists (select 1 from public.platos p where p.negocio_id = n.id), n.umbral_aumento_pct
				from public.negocios n where n.id = :negocio""")
			.param("negocio", negocioId)
			.query((rs, n) -> new Situacion(rs.getBoolean(1), rs.getBoolean(2), rs.getBigDecimal(3)))
			.single();
	}

	/** Los platos que hoy están activos, con el costo y el precio que tenían en ese momento. */
	public List<PlatoAnalizado> analizadosEn(UUID negocioId, Instant momento) {
		return jdbc.sql("""
				select h.costo_porcion, h.precio_carta from public.platos p
				cross join lateral (select c.costo_porcion, c.precio_carta from public.historial_costos_plato c
				    where c.plato_id = p.id and c.fecha_registro <= :momento
				    order by c.fecha_registro desc, c.id desc limit 1) h
				where p.negocio_id = :negocio and p.activo and h.costo_porcion > 0 and h.precio_carta > 0""")
			.param("negocio", negocioId)
			.param("momento", momento.atOffset(ZoneOffset.UTC))
			.query((rs, n) -> new PlatoAnalizado(rs.getBigDecimal(1), rs.getBigDecimal(2)))
			.list();
	}

	/** De cada insumo, el precio que regía en {@code desde} y los siguientes, sin los anulados. */
	public List<PreciosDeInsumo> precios(UUID negocioId, Instant desde) {
		Map<UUID, PreciosDeInsumo> insumos = new LinkedHashMap<>();
		jdbc.sql("""
				select i.id, i.nombre, h.fecha_registro, h.precio_unitario
				from public.ingredientes i
				cross join lateral (
				    (select v.id, v.fecha_registro, v.precio_unitario from public.historial_precios v
				     where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro < :desde
				     order by v.fecha_registro desc, v.id desc limit 1)
				    union all
				    select v.id, v.fecha_registro, v.precio_unitario from public.historial_precios v
				    where v.ingrediente_id = i.id and not v.anulado and v.fecha_registro >= :desde) h
				where i.negocio_id = :negocio order by h.fecha_registro, h.id""")
			.param("negocio", negocioId)
			.param("desde", desde.atOffset(ZoneOffset.UTC))
			.query(rs -> {
				UUID id = rs.getObject("id", UUID.class);
				String nombre = rs.getString("nombre");
				insumos.computeIfAbsent(id, i -> new PreciosDeInsumo(i, nombre, new ArrayList<>()))
					.precios()
					.add(new PrecioRegistrado(rs.getObject("fecha_registro", OffsetDateTime.class).toInstant(),
							rs.getBigDecimal("precio_unitario")));
			});
		return List.copyOf(insumos.values());
	}

	/** Cuántos platos activos usan cada insumo; los que no se usan no están. */
	public Map<UUID, Integer> platosActivos(UUID negocioId, Collection<UUID> insumos) {
		if (insumos.isEmpty()) {
			return Map.of();
		}
		return jdbc.sql("""
				select i.ingrediente_id, count(distinct p.id) from public.plato_items i
				join public.platos p on p.id = i.plato_id
				where p.negocio_id = :negocio and p.activo and i.ingrediente_id in (:insumos)
				group by i.ingrediente_id""")
			.param("negocio", negocioId)
			.param("insumos", insumos)
			.query((rs, n) -> Map.entry(rs.getObject(1, UUID.class), rs.getInt(2)))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

}
