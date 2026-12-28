package ar.com.scandalo.an.repositorio;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.an.dominio.Alerta;
import ar.com.scandalo.an.dominio.AlertaNueva;
import ar.com.scandalo.an.dominio.Severidad;
import ar.com.scandalo.an.dominio.TipoAlerta;

/** ALERTAS y la configuración de avisos de NEGOCIOS. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioAlertas {

	/** Qué avisos quiere el negocio, desde qué aumento, en porcentaje, y si manda el resumen por correo (AN-4). */
	public record Configuracion(BigDecimal umbral, boolean precio, boolean margen, boolean stock,
			boolean resumen) {
	}

	/** {@code proveedor} es null si no viene de un comprobante; {@code platos}, cuántos usan el insumo. */
	public record DatosDeAumento(BigDecimal umbral, String proveedor, int platos) {
	}

	/** {@code tipos} son los que se pueden ver; los demás filtros en null no filtran. */
	public record Filtro(List<TipoAlerta> tipos, Severidad severidad, Boolean leida, boolean resuelta) {
	}

	/** Alertas sin resolver, para los filtros y el resumen. */
	public record Cantidades(int todas, int sinLeer, int altas, int medias, int bajas) {
	}

	private static final String FILTRO = """

			where a.negocio_id = :negocio and a.tipo_alerta in (:tipos) and a.resuelta = :resuelta
			and (cast(:severidad as text) is null or a.nivel_severidad = :severidad)
			and (cast(:leida as boolean) is null or a.leida = :leida)""";

	private final JdbcClient jdbc;

	public RepositorioAlertas(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Configuracion configuracion(UUID negocioId) {
		return jdbc.sql("""
				select umbral_aumento_pct, alerta_precio, alerta_margen, alerta_stock, resumen_diario
				from public.negocios where id = :negocio""")
			.param("negocio", negocioId)
			.query((rs, n) -> new Configuracion(rs.getBigDecimal(1), rs.getBoolean(2), rs.getBoolean(3),
					rs.getBoolean(4), rs.getBoolean(5)))
			.single();
	}

	public void configurar(UUID negocioId, Configuracion c) {
		jdbc.sql("""
				update public.negocios set umbral_aumento_pct = :umbral, alerta_precio = :precio, alerta_margen = :margen,
				    alerta_stock = :stock, resumen_diario = :resumen where id = :negocio""")
			.param("negocio", negocioId)
			.param("umbral", c.umbral())
			.param("precio", c.precio())
			.param("margen", c.margen())
			.param("stock", c.stock())
			.param("resumen", c.resumen())
			.update();
	}

	/**
	 * Lo que hace falta para avisar que aumentaron esos insumos; vacío si el negocio apagó ese aviso.
	 * {@code comprobanteId} es null en un ajuste manual.
	 */
	public Map<UUID, DatosDeAumento> datosDeAumento(UUID negocioId, Collection<UUID> insumos, UUID comprobanteId) {
		return jdbc.sql("""
				select d.id, n.umbral_aumento_pct,
				       (select p.razon_social from public.comprobantes c join public.proveedores p on p.id = c.proveedor_id
				        where c.negocio_id = n.id and c.id = cast(:comprobante as uuid)) as proveedor,
				       (select count(distinct p.id) from public.plato_items i join public.platos p on p.id = i.plato_id
				        where p.negocio_id = n.id and i.ingrediente_id = d.id) as platos
				from public.negocios n, unnest(cast(:insumos as uuid[])) as d (id)
				where n.id = :negocio and n.alerta_precio""")
			.param("negocio", negocioId)
			.param("insumos", insumos.stream().map(UUID::toString).toArray(String[]::new))
			.param("comprobante", comprobanteId)
			.query((rs, n) -> Map.entry(rs.getObject("id", UUID.class),
					new DatosDeAumento(rs.getBigDecimal("umbral_aumento_pct"), rs.getString("proveedor"), rs.getInt("platos"))))
			.list()
			.stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
	}

	/**
	 * Crea las alertas de los tipos que el negocio tiene activados, o actualiza la que ya está abierta para la misma
	 * entidad. Al actualizar, vuelve a «sin
	 * leer» si {@code reabrir} o si pasó a crítica.
	 */
	public void guardar(UUID negocioId, List<AlertaNueva> alertas, boolean reabrir) {
		if (alertas.isEmpty()) {
			return;
		}
		jdbc.sql("""
				insert into public.alertas as a
				    (negocio_id, tipo_alerta, nivel_severidad, titulo, mensaje, entidad_tipo, entidad_id)
				select :negocio, d.tipo, d.severidad, d.titulo, d.mensaje,
				    case d.tipo when 'MARGEN_EN_RIESGO' then 'PLATO' else 'INGREDIENTE' end, d.entidad
				from unnest(cast(:tipos as text[]), cast(:severidades as text[]), cast(:titulos as text[]),
				    cast(:mensajes as text[]), cast(:entidades as uuid[])) as d (tipo, severidad, titulo, mensaje, entidad)
				join public.negocios n on n.id = :negocio
				where case d.tipo when 'MARGEN_EN_RIESGO' then n.alerta_margen when 'STOCK_BAJO' then n.alerta_stock
				    else n.alerta_precio end
				on conflict (negocio_id, tipo_alerta, entidad_id) where not resuelta do update
				set nivel_severidad = excluded.nivel_severidad, titulo = excluded.titulo, mensaje = excluded.mensaje,
				    leida = case when %1$s then false else a.leida end,
				    created_at = case when %1$s then excluded.created_at else a.created_at end"""
			.formatted("(:reabrir or excluded.nivel_severidad = 'CRITICAL' and a.nivel_severidad <> 'CRITICAL')"))
			.param("negocio", negocioId)
			.param("tipos", textos(alertas, a -> a.tipo().name()))
			.param("severidades", textos(alertas, a -> a.severidad().name()))
			.param("titulos", textos(alertas, AlertaNueva::titulo))
			.param("mensajes", textos(alertas, AlertaNueva::mensaje))
			.param("entidades", textos(alertas, a -> a.entidadId().toString()))
			.param("reabrir", reabrir)
			.update();
	}

	private static String[] textos(List<AlertaNueva> alertas, Function<AlertaNueva, String> dato) {
		return alertas.stream().map(dato).toArray(String[]::new);
	}

	/** Da por resueltas las alertas abiertas de ese tipo para esas entidades. */
	public void cerrar(UUID negocioId, TipoAlerta tipo, List<UUID> entidades) {
		if (entidades.isEmpty()) {
			return;
		}
		jdbc.sql("""
				update public.alertas set resuelta = true, leida = true
				where negocio_id = :negocio and tipo_alerta = :tipo and not resuelta and entidad_id in (:entidades)""")
			.param("negocio", negocioId)
			.param("tipo", tipo.name())
			.param("entidades", entidades)
			.update();
	}

	/** Da por resueltas todas las abiertas de ese tipo. */
	public void cerrarTodas(UUID negocioId, TipoAlerta tipo) {
		jdbc.sql("""
				update public.alertas set resuelta = true, leida = true
				where negocio_id = :negocio and tipo_alerta = :tipo and not resuelta""")
			.param("negocio", negocioId)
			.param("tipo", tipo.name())
			.update();
	}

	/** Borra las alertas de una entidad que se elimina. */
	public void eliminarDe(UUID negocioId, UUID entidadId) {
		jdbc.sql("delete from public.alertas where negocio_id = :negocio and entidad_id = :entidad")
			.param("negocio", negocioId)
			.param("entidad", entidadId)
			.update();
	}

	/** Primero las críticas y, dentro de cada severidad, las más nuevas. */
	public List<Alerta> listar(UUID negocioId, Filtro filtro, int limite, long desde) {
		return leer("""
				order by case a.nivel_severidad when 'CRITICAL' then 0 when 'WARNING' then 1 else 2 end,
				    a.created_at desc, a.id""", negocioId, filtro, limite, desde);
	}

	/** Las más nuevas sin resolver, sin importar la severidad (RD-1). */
	public List<Alerta> ultimas(UUID negocioId, List<TipoAlerta> tipos, int cuantas) {
		return leer("order by a.created_at desc, a.id", negocioId, new Filtro(tipos, null, null, false), cuantas, 0);
	}

	private List<Alerta> leer(String orden, UUID negocioId, Filtro filtro, int limite, long desde) {
		return filtrar("""
				select a.id, a.tipo_alerta, a.nivel_severidad, a.titulo, a.mensaje, a.entidad_id, a.leida, a.resuelta,
				       a.created_at,
				       case a.entidad_tipo when 'COMPROBANTE' then (select c.estado from public.comprobantes c
				           where c.id = a.entidad_id and c.negocio_id = a.negocio_id) end as estado
				from public.alertas a""" + FILTRO + "\n" + orden + " limit :limite offset :desde", negocioId, filtro)
			.param("limite", limite)
			.param("desde", desde)
			.query((rs, n) -> new Alerta(rs.getObject("id", UUID.class),
					TipoAlerta.valueOf(rs.getString("tipo_alerta")),
					Severidad.valueOf(rs.getString("nivel_severidad")), rs.getString("titulo"), rs.getString("mensaje"),
					rs.getObject("entidad_id", UUID.class), rs.getString("estado"), rs.getBoolean("leida"),
					rs.getBoolean("resuelta"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
	}

	public int contar(UUID negocioId, Filtro filtro) {
		return filtrar("select count(*) from public.alertas a" + FILTRO, negocioId, filtro).query(Integer.class)
			.single();
	}

	private StatementSpec filtrar(String sql, UUID negocioId, Filtro f) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("tipos", nombres(f.tipos()))
			.param("resuelta", f.resuelta())
			.param("severidad", f.severidad() == null ? null : f.severidad().name())
			.param("leida", f.leida());
	}

	private static List<String> nombres(List<TipoAlerta> tipos) {
		return tipos.stream().map(TipoAlerta::name).toList();
	}

	public Cantidades cantidades(UUID negocioId, List<TipoAlerta> tipos) {
		return jdbc.sql("""
				select count(*), count(*) filter (where not leida),
				    count(*) filter (where nivel_severidad = 'CRITICAL'),
				    count(*) filter (where nivel_severidad = 'WARNING'), count(*) filter (where nivel_severidad = 'INFO')
				from public.alertas where negocio_id = :negocio and not resuelta and tipo_alerta in (:tipos)""")
			.param("negocio", negocioId)
			.param("tipos", nombres(tipos))
			.query((rs, n) -> new Cantidades(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5)))
			.single();
	}

	/** false si no existe entre las que se pueden ver. Resolverla también la da por leída. */
	public boolean marcar(UUID negocioId, List<TipoAlerta> tipos, UUID id, boolean resuelta) {
		return jdbc.sql("""
				update public.alertas set leida = true, resuelta = resuelta or :resuelta
				where negocio_id = :negocio and id = :id and tipo_alerta in (:tipos)""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("tipos", nombres(tipos))
			.param("resuelta", resuelta)
			.update() == 1;
	}

	/**
	 * Marca como leídas todas las abiertas. Saltea las que otra operación está actualizando en este momento:
	 * esa novedad todavía no se vio, y así ninguna de las dos espera a la otra.
	 */
	public void marcarLeidas(UUID negocioId, List<TipoAlerta> tipos) {
		jdbc.sql("""
				update public.alertas set leida = true where id in (
				    select id from public.alertas where negocio_id = :negocio and not leida and not resuelta
				    and tipo_alerta in (:tipos) for update skip locked)""")
			.param("negocio", negocioId)
			.param("tipos", nombres(tipos))
			.update();
	}

}
