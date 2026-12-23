package ar.com.scandalo.pp.repositorio;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.dominio.EstadoPedido;
import ar.com.scandalo.pp.dominio.FormaPago;
import ar.com.scandalo.pp.dominio.Pedido;
import ar.com.scandalo.pp.dominio.Pedido.Renglon;

/** PEDIDOS_PROVEEDOR y PEDIDO_ITEMS (PP-3, PP-4). Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioPedidos {

	/** Datos ya validados para guardar. */
	public record DatosGuardados(UUID proveedorId, LocalDate entrega, FormaPago pago, String observaciones,
			BigDecimal total, List<Renglon> renglones) {
	}

	/** {@code fecha}: la de envío o, en un borrador, la de creación. */
	public record Resumen(UUID id, EstadoPedido estado, CanalEnvio canal, Instant fecha, BigDecimal total,
			int insumos) {
	}

	private final JdbcClient jdbc;

	public RepositorioPedidos(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public UUID insertar(UUID negocioId, UUID usuarioId, DatosGuardados d) {
		UUID id = datos("""
				insert into public.pedidos_proveedor
				    (negocio_id, proveedor_id, total_estimado, fecha_entrega, forma_pago, observaciones, creado_por)
				values (:negocio, :proveedor, :total, :entrega, :pago, :observaciones, :usuario)
				returning id""", negocioId, d).param("proveedor", d.proveedorId())
			.param("usuario", usuarioId)
			.query(UUID.class)
			.single();
		insertarRenglones(id, d.renglones());
		return id;
	}

	/** El pedido ya está bloqueado y es del negocio. */
	public void modificar(UUID negocioId, UUID id, DatosGuardados d) {
		datos("""
				update public.pedidos_proveedor set total_estimado = :total, fecha_entrega = :entrega,
				    forma_pago = :pago, observaciones = :observaciones
				where negocio_id = :negocio and id = :id""", negocioId, d).param("id", id).update();
		jdbc.sql("""
				delete from public.pedido_items where pedido_id in
				(select id from public.pedidos_proveedor where negocio_id = :negocio and id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
		insertarRenglones(id, d.renglones());
	}

	public Optional<Pedido> buscar(UUID negocioId, UUID id) {
		return uno(negocioId, id, "");
	}

	/** Trae el pedido y bloquea su fila hasta el final de la transacción. */
	public Optional<Pedido> bloquear(UUID negocioId, UUID id) {
		return uno(negocioId, id, " for update");
	}

	/** Pasa a Enviado o, con {@code canal} null, vuelve a Borrador. */
	public void marcar(UUID negocioId, UUID id, CanalEnvio canal, Instant enviado) {
		jdbc.sql("""
				update public.pedidos_proveedor set estado = :estado, canal_envio = :canal, fecha_envio = :fecha
				where negocio_id = :negocio and id = :id""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("estado", (canal == null ? EstadoPedido.BORRADOR : EstadoPedido.ENVIADO).name())
			.param("canal", canal == null ? null : canal.name())
			.param("fecha", canal == null ? null : Timestamp.from(enviado))
			.update();
	}

	public void eliminar(UUID negocioId, UUID id) {
		jdbc.sql("delete from public.pedidos_proveedor where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
	}

	/** Los borradores primero, para que no se pierdan, y después los últimos. */
	public List<Resumen> ultimos(UUID negocioId, UUID proveedorId, int limite) {
		return jdbc.sql("""
				select p.id, p.estado, p.canal_envio, coalesce(p.fecha_envio, p.created_at) as fecha, p.total_estimado,
				       (select count(*) from public.pedido_items i where i.pedido_id = p.id) as insumos
				from public.pedidos_proveedor p
				where p.negocio_id = :negocio and p.proveedor_id = :proveedor
				order by p.estado = 'BORRADOR' desc, fecha desc, p.id limit :limite""")
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("limite", limite)
			.query((rs, i) -> new Resumen(rs.getObject("id", UUID.class),
					EstadoPedido.valueOf(rs.getString("estado")), canal(rs), instante(rs, "fecha"),
					rs.getBigDecimal("total_estimado"), rs.getInt("insumos")))
			.list();
	}

	/** Cuándo se mandó el último que todavía no llegó. */
	public Optional<Instant> sinRecibir(UUID negocioId, UUID proveedorId) {
		return jdbc.sql("""
				select fecha_envio from public.pedidos_proveedor
				where negocio_id = :negocio and proveedor_id = :proveedor and estado = 'ENVIADO'
				order by fecha_envio desc limit 1""")
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.query((rs, i) -> instante(rs, "fecha_envio"))
			.optional();
	}

	/** Pedidos que el negocio mandó por correo desde ese momento. */
	public int porCorreoDesde(UUID negocioId, Instant desde) {
		return jdbc.sql("""
				select count(*) from public.pedidos_proveedor
				where negocio_id = :negocio and canal_envio = 'EMAIL' and fecha_envio >= :desde""")
			.param("negocio", negocioId)
			.param("desde", Timestamp.from(desde))
			.query(Integer.class)
			.single();
	}

	/** El proveedor activo que vende ese insumo; si hay varios, el de la última compra. */
	public Optional<UUID> proveedorDe(UUID negocioId, UUID ingredienteId) {
		return jdbc.sql("""
				select p.id from public.proveedores p
				join public.proveedores_ingredientes pi on pi.proveedor_id = p.id and pi.activo
				where p.negocio_id = :negocio and p.activo and pi.ingrediente_id = :insumo
				order by (select max(c.fecha_emision) from public.comprobantes c
				          join public.comprobante_items ci on ci.comprobante_id = c.id
				          where c.negocio_id = p.negocio_id and c.proveedor_id = p.id and c.estado = 'CONFIRMADO'
				          and ci.ingrediente_id = pi.ingrediente_id) desc nulls last, p.razon_social, p.id
				limit 1""")
			.param("negocio", negocioId)
			.param("insumo", ingredienteId)
			.query(UUID.class)
			.optional();
	}

	public String negocio(UUID negocioId) {
		return jdbc.sql("select nombre from public.negocios where id = :negocio")
			.param("negocio", negocioId)
			.query(String.class)
			.single();
	}

	private Optional<Pedido> uno(UUID negocioId, UUID id, String bloqueo) {
		return jdbc
			.sql("""
					select id, proveedor_id, estado, canal_envio, total_estimado, fecha_entrega, forma_pago, observaciones,
					       created_at, fecha_envio
					from public.pedidos_proveedor where negocio_id = :negocio and id = :id""" + bloqueo)
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, i) -> new Pedido(id, rs.getObject("proveedor_id", UUID.class),
					EstadoPedido.valueOf(rs.getString("estado")), canal(rs), rs.getBigDecimal("total_estimado"),
					rs.getObject("fecha_entrega", LocalDate.class),
					rs.getString("forma_pago") == null ? null : FormaPago.valueOf(rs.getString("forma_pago")),
					rs.getString("observaciones"), instante(rs, "created_at"), instante(rs, "fecha_envio"),
					List.of()))
			.optional()
			// Aparte y después del bloqueo: así los renglones son los últimos.
			.map(p -> new Pedido(p.id(), p.proveedorId(), p.estado(), p.canal(), p.total(), p.entrega(), p.pago(),
					p.observaciones(), p.creado(), p.enviado(), renglones(negocioId, id)));
	}

	private List<Renglon> renglones(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select g.id, g.nombre, g.unidad_medida, i.cantidad_solicitada, i.precio_unitario_estimado
				from public.pedido_items i join public.ingredientes g on g.id = i.ingrediente_id
				where g.negocio_id = :negocio and i.pedido_id = :id order by lower(g.nombre), g.id""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, i) -> new Renglon(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("cantidad_solicitada"),
					rs.getBigDecimal("precio_unitario_estimado")))
			.list();
	}

	private void insertarRenglones(UUID id, List<Renglon> renglones) {
		jdbc.sql("""
				insert into public.pedido_items (pedido_id, ingrediente_id, cantidad_solicitada, precio_unitario_estimado)
				select :pedido, insumo, cantidad, precio
				from unnest(cast(:insumos as uuid[]), cast(:cantidades as numeric[]), cast(:precios as numeric[]))
				    as t (insumo, cantidad, precio)""")
			.param("pedido", id)
			.param("insumos", renglones.stream().map(r -> r.ingredienteId().toString()).toArray(String[]::new))
			.param("cantidades", renglones.stream().map(r -> r.cantidad().toPlainString()).toArray(String[]::new))
			.param("precios",
					renglones.stream()
						.map(r -> r.precio() == null ? null : r.precio().toPlainString())
						.toArray(String[]::new))
			.update();
	}

	private JdbcClient.StatementSpec datos(String sql, UUID negocioId, DatosGuardados d) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("total", d.total())
			.param("entrega", d.entrega())
			.param("pago", d.pago() == null ? null : d.pago().name())
			.param("observaciones", d.observaciones());
	}

	private static CanalEnvio canal(ResultSet rs) throws SQLException {
		String canal = rs.getString("canal_envio");
		return canal == null ? null : CanalEnvio.valueOf(canal);
	}

	private static Instant instante(ResultSet rs, String columna) throws SQLException {
		Timestamp fecha = rs.getTimestamp(columna);
		return fecha == null ? null : fecha.toInstant();
	}

}
