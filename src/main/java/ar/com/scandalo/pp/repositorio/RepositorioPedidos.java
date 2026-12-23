package ar.com.scandalo.pp.repositorio;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.id.dominio.TipoComprobante;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pp.dominio.CanalEnvio;
import ar.com.scandalo.pp.dominio.EstadoPedido;
import ar.com.scandalo.pp.dominio.FormaPago;
import ar.com.scandalo.pp.dominio.Pedido;
import ar.com.scandalo.pp.dominio.Pedido.Renglon;

/** PEDIDOS_PROVEEDOR y PEDIDO_ITEMS (PP-3 a PP-5). Todo método filtra por negocio (RNF-05). */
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

	/** Pedido enviado que todavía no llegó. */
	public record Pendiente(UUID id, Instant enviado, BigDecimal total, List<UUID> insumos) {
	}

	/** El comprobante que completó un pedido. */
	public record ComprobanteDelPedido(UUID id, TipoComprobante tipo, String numero, LocalDate fecha) {
	}

	/** Lo que trajo un comprobante; {@code unidad} es la del papel y {@code unidadInsumo}, la del insumo. */
	public record Traido(UUID ingredienteId, String nombre, Unidad unidadInsumo, BigDecimal cantidad, Unidad unidad) {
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

	/** Cuándo se mandó, desde esa fecha, el último que todavía no llegó. */
	public Optional<Instant> sinRecibir(UUID negocioId, UUID proveedorId, Instant desde) {
		return jdbc.sql("""
				select fecha_envio from public.pedidos_proveedor
				where negocio_id = :negocio and proveedor_id = :proveedor and estado = 'ENVIADO'
				and fecha_envio >= :desde order by fecha_envio desc limit 1""")
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("desde", Timestamp.from(desde))
			.query((rs, i) -> instante(rs, "fecha_envio"))
			.optional();
	}

	/** Los enviados desde esa fecha que todavía no llegaron. */
	public List<Pendiente> pendientes(UUID negocioId, UUID proveedorId, Instant desde) {
		return jdbc.sql("""
				select p.id, p.fecha_envio, p.total_estimado,
				       array(select i.ingrediente_id from public.pedido_items i where i.pedido_id = p.id) as insumos
				from public.pedidos_proveedor p
				where p.negocio_id = :negocio and p.proveedor_id = :proveedor and p.estado = 'ENVIADO'
				and p.fecha_envio >= :desde order by p.fecha_envio desc, p.id""")
			.param("negocio", negocioId)
			.param("proveedor", proveedorId)
			.param("desde", Timestamp.from(desde))
			.query((rs, i) -> new Pendiente(rs.getObject("id", UUID.class), instante(rs, "fecha_envio"),
					rs.getBigDecimal("total_estimado"), List.of((UUID[]) rs.getArray("insumos").getArray())))
			.list();
	}

	/** Pasa a Completado; el pedido ya está bloqueado y es del negocio. */
	public void recibir(UUID negocioId, Pedido pedido, Map<UUID, BigDecimal> cantidades, Instant cuando) {
		jdbc.sql("""
				update public.pedidos_proveedor set estado = 'COMPLETADO', fecha_recepcion = :fecha
				where negocio_id = :negocio and id = :id""")
			.param("negocio", negocioId)
			.param("id", pedido.id())
			.param("fecha", Timestamp.from(cuando))
			.update();
		List<UUID> insumos = pedido.renglones().stream().map(Renglon::ingredienteId).toList();
		jdbc.sql("""
				update public.pedido_items i set cantidad_recibida = t.cantidad
				from unnest(cast(:insumos as uuid[]), cast(:cantidades as numeric[])) as t (insumo, cantidad)
				where i.pedido_id = :id and i.ingrediente_id = t.insumo""")
			.param("id", pedido.id())
			.param("insumos", insumos.stream().map(UUID::toString).toArray(String[]::new))
			.param("cantidades",
					insumos.stream()
						.map(i -> cantidades.getOrDefault(i, BigDecimal.ZERO).toPlainString())
						.toArray(String[]::new))
			.update();
	}

	/** El pedido que completó ese comprobante, si hubo uno, vuelve a Enviado sin nada recibido. */
	public void deshacerRecepcion(UUID negocioId, UUID comprobanteId) {
		jdbc.sql("""
				with pedido as (
				    update public.pedidos_proveedor set estado = 'ENVIADO', fecha_recepcion = null
				    where negocio_id = :negocio and estado = 'COMPLETADO' and id =
				        (select pedido_id from public.comprobantes where negocio_id = :negocio and id = :comprobante)
				    returning id)
				update public.pedido_items set cantidad_recibida = null where pedido_id in (select id from pedido)""")
			.param("negocio", negocioId)
			.param("comprobante", comprobanteId)
			.update();
	}

	/** El que lo completó; los anulados y los que están por revisar no cuentan. */
	public Optional<ComprobanteDelPedido> comprobante(UUID negocioId, UUID pedidoId) {
		return jdbc.sql("""
				select id, tipo, numero_comprobante, fecha_emision from public.comprobantes
				where negocio_id = :negocio and pedido_id = :pedido and estado = 'CONFIRMADO'""")
			.param("negocio", negocioId)
			.param("pedido", pedidoId)
			.query((rs, i) -> new ComprobanteDelPedido(rs.getObject("id", UUID.class),
					TipoComprobante.valueOf(rs.getString("tipo")), rs.getString("numero_comprobante"),
					rs.getObject("fecha_emision", LocalDate.class)))
			.optional();
	}

	/** Renglones de un comprobante con insumos que no estaban en el pedido. */
	public List<Traido> fueraDelPedido(UUID negocioId, UUID comprobanteId) {
		return jdbc.sql("""
				select g.id, g.nombre, g.unidad_medida, ci.cantidad, ci.unidad
				from public.comprobante_items ci join public.comprobantes c on c.id = ci.comprobante_id
				join public.ingredientes g on g.id = ci.ingrediente_id
				where c.negocio_id = :negocio and c.id = :comprobante and not ci.excluido
				and not exists (select 1 from public.pedido_items i
				    where i.pedido_id = c.pedido_id and i.ingrediente_id = ci.ingrediente_id)
				order by lower(g.nombre), g.id""")
			.param("negocio", negocioId)
			.param("comprobante", comprobanteId)
			.query((rs, i) -> new Traido(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("cantidad"),
					Unidad.valueOf(rs.getString("unidad"))))
			.list();
	}

	/** Suelta los comprobantes anulados o por revisar que lo nombran, para poder eliminarlo. */
	public void desvincular(UUID negocioId, UUID pedidoId) {
		jdbc.sql("""
				update public.comprobantes set pedido_id = null
				where negocio_id = :negocio and pedido_id = :pedido and estado <> 'CONFIRMADO'""")
			.param("negocio", negocioId)
			.param("pedido", pedidoId)
			.update();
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
					       created_at, fecha_envio, fecha_recepcion
					from public.pedidos_proveedor where negocio_id = :negocio and id = :id""" + bloqueo)
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, i) -> new Pedido(id, rs.getObject("proveedor_id", UUID.class),
					EstadoPedido.valueOf(rs.getString("estado")), canal(rs), rs.getBigDecimal("total_estimado"),
					rs.getObject("fecha_entrega", LocalDate.class),
					rs.getString("forma_pago") == null ? null : FormaPago.valueOf(rs.getString("forma_pago")),
					rs.getString("observaciones"), instante(rs, "created_at"), instante(rs, "fecha_envio"),
					instante(rs, "fecha_recepcion"), List.of()))
			.optional()
			// Aparte y después del bloqueo: así los renglones son los últimos.
			.map(p -> new Pedido(p.id(), p.proveedorId(), p.estado(), p.canal(), p.total(), p.entrega(), p.pago(),
					p.observaciones(), p.creado(), p.enviado(), p.recibido(), renglones(negocioId, id)));
	}

	private List<Renglon> renglones(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select g.id, g.nombre, g.unidad_medida, i.cantidad_solicitada, i.precio_unitario_estimado,
				       i.cantidad_recibida
				from public.pedido_items i join public.ingredientes g on g.id = i.ingrediente_id
				where g.negocio_id = :negocio and i.pedido_id = :id order by lower(g.nombre), g.id""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, i) -> new Renglon(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("cantidad_solicitada"),
					rs.getBigDecimal("precio_unitario_estimado"), rs.getBigDecimal("cantidad_recibida")))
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
