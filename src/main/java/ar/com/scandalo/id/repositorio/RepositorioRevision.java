package ar.com.scandalo.id.repositorio;

import static ar.com.scandalo.comun.repositorio.Columnas.textos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.ItemRevisado;
import ar.com.scandalo.id.dominio.Sugerencias;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.in.dominio.Unidad;

/** Lectura, borrador y confirmación de un comprobante (ID-3). Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioRevision {

	/** Renglones de compras anteriores que se miran para sugerir. */
	private static final int COMPRAS_MIRADAS = 1000;

	/** Los renglones de :ids y las demás columnas, para el comprobante que está en la tabla de %s. */
	private static final String RENGLONES = """
			insert into public.comprobante_items (id, comprobante_id, ingrediente_id, descripcion, cantidad, unidad,
			    precio_unitario, subtotal, dudoso, excluido)
			select d.id, c.id, d.ingrediente, d.descripcion, d.cantidad, d.unidad, d.precio, d.subtotal, d.dudoso,
			       d.excluido
			from %s c, unnest(cast(:ids as uuid[]), cast(:ingredientes as uuid[]), cast(:descripciones as text[]),
			    cast(:cantidades as numeric[]), cast(:unidades as text[]), cast(:precios as numeric[]),
			    cast(:subtotales as numeric[]), cast(:dudosos as boolean[]), cast(:excluidos as boolean[]))
			    as d (id, ingrediente, descripcion, cantidad, unidad, precio, subtotal, dudoso, excluido)""";

	private static final String ESTADO = "case when cast(:confirma as uuid) is null then 'POR_REVISAR' else 'CONFIRMADO' end";

	private static final String CONFIRMADO_AT = "case when cast(:confirma as uuid) is not null then now() end";

	/**
	 * {@code proveedorLeido}, {@code cuitLeido}, {@code impuestos} y {@code dudas} vienen de la lectura;
	 * {@code aMano}, si los datos los completa el usuario (ID-4).
	 */
	public record Encabezado(EstadoComprobante estado, TipoComprobante tipo, UUID proveedorId, String numero,
			LocalDate fecha, BigDecimal total, String archivo, Instant cargado, String proveedorLeido,
			String cuitLeido, BigDecimal impuestos, List<String> dudas, boolean aMano, UUID pedidoId) {
	}

	/** Encabezado ya validado; lo que falta es null. {@code pedidoId}: el pedido que recibe (PP-5). */
	public record DatosGuardados(TipoComprobante tipo, UUID proveedorId, String numero, LocalDate fecha,
			BigDecimal total, List<String> dudas, UUID pedidoId) {
	}

	/** Comprobante que puede ser de la misma compra. */
	public record Parecido(TipoComprobante tipo, String numero, LocalDate fecha) {
	}

	/** Insumo para elegir, con su costo vigente y la fecha de su última factura confirmada. */
	public record InsumoVinculable(UUID id, String nombre, Unidad unidad, BigDecimal precio,
			LocalDate ultimaFactura) {
	}

	private final JdbcClient jdbc;

	public RepositorioRevision(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Encabezado> buscar(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select c.estado, c.tipo, c.proveedor_id, c.numero_comprobante, c.fecha_emision, c.monto_total,
				       c.ruta_archivo, c.created_at, t.resultado ->> 'proveedor' as proveedor_leido,
				       t.resultado ->> 'cuit' as cuit_leido, cast(t.resultado ->> 'impuestos' as numeric) as impuestos,
				       array(select jsonb_array_elements_text(coalesce(t.resultado -> 'dudas', '[]'))) as dudas,
				       c.origen = 'MANUAL' or c.estado = 'CON_ERROR' as a_mano, c.pedido_id
				from public.comprobantes c left join public.tareas_ocr t on t.id = c.tarea_ocr_id
				where c.negocio_id = :negocio and c.id = :id""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(RepositorioRevision::encabezado)
			.optional();
	}

	/** En el orden del papel: los identificadores se crean ordenados. */
	public List<ItemRevisado> items(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select i.* from public.comprobante_items i join public.comprobantes c on c.id = i.comprobante_id
				where c.negocio_id = :negocio and c.id = :id order by i.id""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, n) -> new ItemRevisado(rs.getString("descripcion"), rs.getBigDecimal("cantidad"),
					rs.getString("unidad") == null ? null : Unidad.valueOf(rs.getString("unidad")),
					rs.getBigDecimal("precio_unitario"), rs.getBigDecimal("subtotal"), rs.getBoolean("dudoso"),
					rs.getBoolean("excluido"), rs.getObject("ingrediente_id", UUID.class)))
			.list();
	}

	public List<InsumoVinculable> insumos(UUID negocioId) {
		return jdbc.sql("""
				select i.id, i.nombre, i.unidad_medida, nullif(i.costo_unitario_actual, 0) as precio, f.fecha
				from public.ingredientes i
				left join (select h.ingrediente_id, max(c.fecha_emision) as fecha
				           from public.historial_precios h join public.comprobantes c on c.id = h.comprobante_id
				           where c.negocio_id = :negocio and not h.anulado group by h.ingrediente_id) f
				    on f.ingrediente_id = i.id
				where i.negocio_id = :negocio order by i.nombre, i.id""")
			.param("negocio", negocioId)
			.query((rs, n) -> new InsumoVinculable(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("precio"),
					rs.getObject("fecha", LocalDate.class)))
			.list();
	}

	/** Último insumo elegido para cada descripción en los comprobantes confirmados del proveedor. */
	public Map<String, UUID> compras(UUID negocioId, UUID proveedorId) {
		Map<String, UUID> compras = new LinkedHashMap<>();
		jdbc.sql("""
				select i.descripcion, i.ingrediente_id
				from public.comprobante_items i join public.comprobantes c on c.id = i.comprobante_id
				where c.negocio_id = :negocio and c.proveedor_id = cast(:proveedor as uuid) and c.estado = 'CONFIRMADO'
				and i.ingrediente_id is not null and not i.excluido
				order by c.confirmado_at desc, i.id limit :limite""")
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("limite", COMPRAS_MIRADAS)
			.query(rs -> {
				compras.putIfAbsent(Sugerencias.clave(rs.getString("descripcion")),
						rs.getObject("ingrediente_id", UUID.class));
			});
		return compras;
	}

	/** Cuándo se cargó el comprobante ya confirmado con el mismo proveedor, tipo y número (ID-3.1). */
	public Optional<Instant> repetido(UUID negocioId, UUID proveedorId, TipoComprobante tipo, String numero) {
		return jdbc.sql("""
				select created_at from public.comprobantes
				where negocio_id = :negocio and proveedor_id = cast(:proveedor as uuid) and tipo = :tipo
				and numero_comprobante = cast(:numero as text) and estado = 'CONFIRMADO'""")
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("tipo", tipo.name())
			.param("numero", numero)
			.query((rs, n) -> rs.getObject("created_at", OffsetDateTime.class).toInstant())
			.optional();
	}

	/**
	 * Comprobantes confirmados que pueden ser de la misma compra: del mismo proveedor, del otro tipo, con fecha a
	 * no más de {@code dias} y que sumaron stock de alguno de estos insumos (IN-4). Del más nuevo al más viejo.
	 */
	public List<Parecido> parecidos(UUID negocioId, DatosGuardados d, Set<UUID> insumos, int dias) {
		if (insumos.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				select c.tipo, c.numero_comprobante, c.fecha_emision from public.comprobantes c
				where c.negocio_id = :negocio and c.proveedor_id = :proveedor and c.tipo <> :tipo
				and c.estado = 'CONFIRMADO' and abs(c.fecha_emision - :fecha) <= :dias
				and exists (select 1 from public.movimientos_stock m
				    where m.negocio_id = c.negocio_id and m.comprobante_id = c.id and m.ingrediente_id in (:insumos)
				    and m.tipo_movimiento = 'ENTRADA_COMPRA')
				order by c.fecha_emision desc, c.id""")
			.param("negocio", negocioId)
			.param("proveedor", d.proveedorId())
			.param("tipo", d.tipo().name())
			.param("fecha", d.fecha())
			.param("dias", dias)
			.param("insumos", insumos)
			.query((rs, n) -> new Parecido(TipoComprobante.valueOf(rs.getString("tipo")),
					rs.getString("numero_comprobante"), rs.getObject("fecha_emision", LocalDate.class)))
			.list();
	}

	/**
	 * Comprobante cargado a mano, sin archivo ni tarea de lectura (ID-4). Queda confirmado si viene quién lo
	 * confirma, y por revisar si es null. Si hay otro confirmado igual, la base lanza DuplicateKeyException (ID-3.1).
	 */
	public UUID insertar(UUID negocioId, DatosGuardados d, List<ItemRevisado> items, UUID confirma) {
		return conDatos("""
				with nuevo as (
				    insert into public.comprobantes (negocio_id, tipo, proveedor_id, numero_comprobante, fecha_emision,
				        monto_total, pedido_id, origen, estado, confirmado_por, confirmado_at)
				    values (:negocio, :tipo, cast(:proveedor as uuid), :numero, cast(:fecha as date), :total,
				        cast(:pedido as uuid), 'MANUAL', %s, cast(:confirma as uuid), %s)
				    returning id),
				renglones as (%s)
				select id from nuevo""".formatted(ESTADO, CONFIRMADO_AT, RENGLONES.formatted("nuevo")), negocioId, d, items,
				confirma)
			.query(UUID.class)
			.single();
	}

	/**
	 * Reemplaza el encabezado, las dudas que siguen sin resolver y todos los renglones. Uno «Con error» cuenta como
	 * cargado a mano (ID-2.2). Queda confirmado o por revisar igual que en {@link #insertar}.
	 */
	public void guardar(UUID negocioId, UUID id, DatosGuardados d, List<ItemRevisado> items, UUID confirma) {
		conDatos("""
				with propio as (
				    select id, tarea_ocr_id from public.comprobantes where negocio_id = :negocio and id = :id),
				dudas as (
				    update public.tareas_ocr
				    set resultado = jsonb_set(coalesce(resultado, '{}'), '{dudas}', to_jsonb(string_to_array(:dudas, ',')))
				    where negocio_id = :negocio and id = (select tarea_ocr_id from propio)),
				anteriores as (
				    delete from public.comprobante_items where comprobante_id in (select id from propio)),
				renglones as (%s)
				update public.comprobantes
				set tipo = :tipo, proveedor_id = cast(:proveedor as uuid), numero_comprobante = :numero,
				    fecha_emision = cast(:fecha as date), monto_total = :total, pedido_id = cast(:pedido as uuid),
				    origen = case when estado = 'CON_ERROR' then 'MANUAL' else origen end, estado = %s,
				    confirmado_por = cast(:confirma as uuid), confirmado_at = %s
				where negocio_id = :negocio and id = :id"""
			.formatted(RENGLONES.formatted("propio"), ESTADO, CONFIRMADO_AT), negocioId, d, items, confirma)
			.param("id", id)
			.param("dudas", String.join(",", d.dudas()))
			.update();
	}

	private StatementSpec conDatos(String sql, UUID negocioId, DatosGuardados d, List<ItemRevisado> items,
			UUID confirma) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("tipo", d.tipo().name())
			.param("proveedor", d.proveedorId())
			.param("numero", d.numero())
			.param("fecha", d.fecha())
			.param("total", d.total())
			.param("pedido", d.pedidoId())
			.param("confirma", confirma)
			.param("ids", textos(idsOrdenados(items.size()), id -> id))
			.param("ingredientes", textos(items, ItemRevisado::ingredienteId))
			.param("descripciones", textos(items, ItemRevisado::descripcion))
			.param("cantidades", textos(items, ItemRevisado::cantidad))
			.param("unidades", textos(items, i -> i.unidad() == null ? null : i.unidad().name()))
			.param("precios", textos(items, ItemRevisado::precio))
			.param("subtotales", textos(items, ItemRevisado::subtotal))
			.param("dudosos", textos(items, ItemRevisado::dudoso))
			.param("excluidos", textos(items, ItemRevisado::excluido));
	}

	/** UUID versión 7 con el número de orden en el campo de 12 bits, como los del servicio OCR. */
	private static List<UUID> idsOrdenados(int cuantos) {
		long base = System.currentTimeMillis() << 16 | 0x7000;
		List<UUID> ids = new ArrayList<>();
		for (int n = 0; n < cuantos; n++) {
			ids.add(new UUID(base | n, ThreadLocalRandom.current().nextLong() >>> 2 | 1L << 63));
		}
		return ids;
	}

	private static Encabezado encabezado(ResultSet rs, int n) throws SQLException {
		return new Encabezado(EstadoComprobante.valueOf(rs.getString("estado")),
				TipoComprobante.valueOf(rs.getString("tipo")), rs.getObject("proveedor_id", UUID.class),
				rs.getString("numero_comprobante"), rs.getObject("fecha_emision", LocalDate.class),
				rs.getBigDecimal("monto_total"), rs.getString("ruta_archivo"),
				rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getString("proveedor_leido"),
				rs.getString("cuit_leido"), rs.getBigDecimal("impuestos"),
				List.of((String[]) rs.getArray("dudas").getArray()), rs.getBoolean("a_mano"),
				rs.getObject("pedido_id", UUID.class));
	}

}
