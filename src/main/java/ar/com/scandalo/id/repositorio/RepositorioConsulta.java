package ar.com.scandalo.id.repositorio;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.id.dominio.EstadoComprobante;
import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.in.dominio.Unidad;

/** Detalle, anulación y gasto de los comprobantes (CU-12, ID-5). Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioConsulta {

	/** Quién confirmó o anuló y cuándo. */
	public record Firma(String nombre, Instant momento) {
	}

	/** Pedido que completó el comprobante (PP-5). */
	public record PedidoRecibido(UUID id, Instant enviado) {
	}

	/**
	 * {@code archivo} es la ruta del original; null si no tiene. {@code anulado} es null si sigue confirmado;
	 * {@code pedido}, si no completó ninguno o se anuló.
	 */
	public record Ficha(EstadoComprobante estado, TipoComprobante tipo, String proveedor, String cuit, String numero,
			LocalDate fecha, BigDecimal total, String archivo, Instant cargado, Firma confirmado, Firma anulado,
			PedidoRecibido pedido) {
	}

	/** {@code insumo} es null si el renglón quedó afuera sin vincular. */
	public record ItemComprado(String descripcion, BigDecimal cantidad, Unidad unidad, BigDecimal precio,
			BigDecimal subtotal, boolean excluido, String insumo) {
	}

	/** {@code pedidoId} es el que había completado; null si ninguno. */
	public record Anulado(UUID pedidoId) {
	}

	/** Proveedor para filtrar la lista, activo o no. */
	public record ProveedorConComprobantes(UUID id, String razonSocial) {
	}

	private final JdbcClient jdbc;

	public RepositorioConsulta(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public Optional<Ficha> buscar(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select c.*, p.razon_social, p.cuit, uc.nombre as confirmo, ua.nombre as anulo,
				       o.id as pedido, o.fecha_envio as pedido_enviado
				from public.comprobantes c left join public.proveedores p on p.id = c.proveedor_id
				left join public.usuarios uc on uc.id = c.confirmado_por
				left join public.usuarios ua on ua.id = c.anulado_por
				left join public.pedidos_proveedor o on o.id = c.pedido_id and c.estado = 'CONFIRMADO'
				where c.negocio_id = :negocio and c.id = :id""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, n) -> new Ficha(EstadoComprobante.valueOf(rs.getString("estado")),
					TipoComprobante.valueOf(rs.getString("tipo")), rs.getString("razon_social"), rs.getString("cuit"),
					rs.getString("numero_comprobante"), rs.getObject("fecha_emision", LocalDate.class),
					rs.getBigDecimal("monto_total"), rs.getString("ruta_archivo"),
					rs.getObject("created_at", OffsetDateTime.class).toInstant(),
					firma(rs, "confirmo", "confirmado_at"), firma(rs, "anulo", "anulado_at"),
					rs.getObject("pedido") == null ? null
							: new PedidoRecibido(rs.getObject("pedido", UUID.class),
									rs.getObject("pedido_enviado", OffsetDateTime.class).toInstant())))
			.optional();
	}

	/** En el orden del papel. */
	public List<ItemComprado> items(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select ci.*, i.nombre as insumo
				from public.comprobante_items ci join public.comprobantes c on c.id = ci.comprobante_id
				left join public.ingredientes i on i.id = ci.ingrediente_id
				where c.negocio_id = :negocio and c.id = :id order by ci.id""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, n) -> new ItemComprado(rs.getString("descripcion"), rs.getBigDecimal("cantidad"),
					rs.getString("unidad") == null ? null : Unidad.valueOf(rs.getString("unidad")),
					rs.getBigDecimal("precio_unitario"), rs.getBigDecimal("subtotal"), rs.getBoolean("excluido"),
					rs.getString("insumo")))
			.list();
	}

	/**
	 * Lo anula y lo deja bloqueado hasta el final de la transacción, para que nadie más lo anule a la vez. Vacío, sin
	 * cambiar nada, si no existe o no está confirmado.
	 */
	public Optional<Anulado> anular(UUID negocioId, UUID id, UUID usuarioId) {
		return jdbc.sql("""
				update public.comprobantes set estado = 'ANULADO', anulado_por = :usuario, anulado_at = now()
				where negocio_id = :negocio and id = :id and estado = 'CONFIRMADO'
				returning pedido_id""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("usuario", usuarioId)
			.query((rs, n) -> new Anulado(rs.getObject("pedido_id", UUID.class)))
			.optional();
	}

	/** Suma de los ítems de las facturas confirmadas con fecha desde {@code desde} y antes de {@code hasta}. */
	public Map<String, BigDecimal> gastos(UUID negocioId, LocalDate desde, LocalDate hasta) {
		Map<String, BigDecimal> gastos = new HashMap<>();
		jdbc.sql("""
				select i.categoria, sum(ci.subtotal) as monto
				from public.comprobantes c join public.comprobante_items ci on ci.comprobante_id = c.id
				join public.ingredientes i on i.id = ci.ingrediente_id
				where c.negocio_id = :negocio and c.estado = 'CONFIRMADO' and c.tipo = 'FACTURA'
				and c.fecha_emision >= :desde and c.fecha_emision < :hasta and not ci.excluido
				and ci.subtotal is not null
				group by i.categoria""")
			.param("negocio", negocioId)
			.param("desde", desde)
			.param("hasta", hasta)
			.query(rs -> {
				gastos.put(rs.getString("categoria"), rs.getBigDecimal("monto"));
			});
		return gastos;
	}

	/** Suma de los totales de las facturas confirmadas del mismo período. */
	public BigDecimal facturado(UUID negocioId, LocalDate desde, LocalDate hasta) {
		return jdbc.sql("""
				select coalesce(sum(monto_total), 0) from public.comprobantes
				where negocio_id = :negocio and estado = 'CONFIRMADO' and tipo = 'FACTURA'
				and fecha_emision >= :desde and fecha_emision < :hasta""")
			.param("negocio", negocioId)
			.param("desde", desde)
			.param("hasta", hasta)
			.query(BigDecimal.class)
			.single();
	}

	/** Los que tienen algún comprobante, también si están inactivos. */
	public List<ProveedorConComprobantes> proveedores(UUID negocioId) {
		return jdbc.sql("""
				select p.id, p.razon_social from public.proveedores p
				where p.negocio_id = :negocio
				and exists (select 1 from public.comprobantes c where c.negocio_id = :negocio and c.proveedor_id = p.id)
				order by lower(p.razon_social), p.id""")
			.param("negocio", negocioId)
			.query((rs, n) -> new ProveedorConComprobantes(rs.getObject("id", UUID.class),
					rs.getString("razon_social")))
			.list();
	}

	private static Firma firma(ResultSet rs, String nombre, String momento) throws SQLException {
		OffsetDateTime cuando = rs.getObject(momento, OffsetDateTime.class);
		return cuando == null ? null : new Firma(rs.getString(nombre), cuando.toInstant());
	}

}
