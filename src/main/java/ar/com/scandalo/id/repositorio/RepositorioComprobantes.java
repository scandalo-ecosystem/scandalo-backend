package ar.com.scandalo.id.repositorio;

import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.math.BigDecimal;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.TipoComprobante;

/** COMPROBANTES y la cola TAREAS_OCR. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioComprobantes {

	/** Filtros ya validados; null no filtra y {@code texto} vacío no busca. Las fechas son del comprobante. */
	public record Filtro(String texto, EstadoComprobante estado, LocalDate desde, LocalDate hasta, UUID proveedorId) {
	}

	/**
	 * {@code archivo} es la ruta del original; null si se cargó a mano. {@code motivo} dice por qué quedó con
	 * error.
	 */
	public record Renglon(UUID id, TipoComprobante tipo, String numero, String proveedor, String cuit, String rubro,
			LocalDate fecha, BigDecimal total, EstadoComprobante estado, String motivo, String archivo,
			Instant cargado) {
	}

	/** Lo que hace falta para descartarlo. */
	public record Descartable(EstadoComprobante estado, UUID tarea, String archivo) {
	}

	private static final String FILTRO = """

			from public.comprobantes c left join public.proveedores p on p.id = c.proveedor_id
			left join public.tareas_ocr t on t.id = c.tarea_ocr_id
			where c.negocio_id = :negocio
			and (cast(:estado as text) is null or c.estado = :estado)
			and (cast(:desdeFecha as date) is null or c.fecha_emision >= :desdeFecha)
			and (cast(:hastaFecha as date) is null or c.fecha_emision <= :hastaFecha)
			and (cast(:proveedor as uuid) is null or c.proveedor_id = :proveedor)
			and (:texto = '' or strpos(%1$s, %3$s) > 0 or strpos(%2$s, %3$s) > 0)"""
		.formatted(sinAcentos("coalesce(c.numero_comprobante, '')"), sinAcentos("coalesce(p.razon_social, '')"),
				sinAcentos(":texto"));

	private final JdbcClient jdbc;

	public RepositorioComprobantes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Pone el archivo en la cola de lectura y crea su comprobante «En proceso» (ID-1). */
	public UUID insertarPendiente(UUID negocioId, UUID usuarioId, TipoComprobante tipo, UUID proveedorId,
			String ruta) {
		return jdbc.sql("""
				with tarea as (
				    insert into public.tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo)
				    values (:negocio, :usuario, 'COMPROBANTE', :ruta) returning id)
				insert into public.comprobantes (negocio_id, proveedor_id, tarea_ocr_id, tipo, origen, ruta_archivo)
				select :negocio, cast(:proveedor as uuid), tarea.id, :tipo, 'OCR', :ruta from tarea
				returning id""")
			.param("negocio", negocioId)
			.param("usuario", usuarioId)
			.param("proveedor", proveedorId)
			.param("tipo", tipo.name())
			.param("ruta", ruta)
			.query(UUID.class)
			.single();
	}

	/** Los más nuevos primero. */
	public List<Renglon> listar(UUID negocioId, Filtro f, int limite, long desde) {
		return filtrar("""
				select c.id, c.tipo, c.numero_comprobante, p.razon_social, p.cuit, p.rubro, c.fecha_emision,
				       c.monto_total, c.estado,
				       case when c.estado = 'CON_ERROR' then t.error end as motivo, c.ruta_archivo, c.created_at""" + FILTRO
				+ " order by c.created_at desc, c.id limit :limite offset :desde", negocioId, f)
			.param("limite", limite)
			.param("desde", desde)
			.query((rs, i) -> new Renglon(rs.getObject("id", UUID.class), TipoComprobante.valueOf(rs.getString("tipo")),
					rs.getString("numero_comprobante"), rs.getString("razon_social"), rs.getString("cuit"),
					rs.getString("rubro"), rs.getObject("fecha_emision", LocalDate.class),
					rs.getBigDecimal("monto_total"), EstadoComprobante.valueOf(rs.getString("estado")),
					rs.getString("motivo"), rs.getString("ruta_archivo"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant()))
			.list();
	}

	public int contar(UUID negocioId, Filtro f) {
		return filtrar("select count(*)" + FILTRO, negocioId, f).query(Integer.class).single();
	}

	/** Ruta del original; vacío si el comprobante no es del negocio o no tiene archivo. */
	public Optional<String> archivo(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select ruta_archivo from public.comprobantes
				where negocio_id = :negocio and id = :id and ruta_archivo is not null""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(String.class)
			.optional();
	}

	/** Lo bloquea hasta el final de la transacción, para que nadie lo confirme mientras se descarta. */
	public Optional<Descartable> bloquear(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select estado, tarea_ocr_id, ruta_archivo from public.comprobantes
				where negocio_id = :negocio and id = :id for update""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, i) -> new Descartable(EstadoComprobante.valueOf(rs.getString("estado")),
					rs.getObject("tarea_ocr_id", UUID.class), rs.getString("ruta_archivo")))
			.optional();
	}

	/** Borra el comprobante con sus ítems y su tarea de lectura. */
	public void borrar(UUID negocioId, UUID id, UUID tareaId) {
		jdbc.sql("delete from public.comprobantes where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
		jdbc.sql("delete from public.tareas_ocr where negocio_id = :negocio and id = cast(:tarea as uuid)")
			.param("negocio", negocioId)
			.param("tarea", tareaId)
			.update();
	}

	private JdbcClient.StatementSpec filtrar(String sql, UUID negocioId, Filtro f) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("texto", f.texto())
			.param("estado", f.estado() == null ? null : f.estado().name())
			.param("desdeFecha", f.desde(), Types.DATE)
			.param("hastaFecha", f.hasta(), Types.DATE)
			.param("proveedor", f.proveedorId(), Types.OTHER);
	}

}
