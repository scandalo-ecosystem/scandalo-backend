package ar.com.scandalo.in.repositorio;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.MovimientoStock;
import ar.com.scandalo.in.dominio.StockCambiado;
import ar.com.scandalo.in.dominio.StockDeCompra;
import ar.com.scandalo.in.dominio.TipoMovimiento;
import ar.com.scandalo.in.dominio.Unidad;

/** MOVIMIENTOS_STOCK y el stock vigente de INGREDIENTES. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioStock {

	/** De dónde sale un movimiento: comprobante o motivo, uno solo. */
	public record Origen(TipoMovimiento tipo, UUID comprobanteId, String motivo, UUID usuarioId) {
	}

	/** Lo que usó una venta de un insumo; negativo si vuelve. */
	public record Salida(UUID ventaId, UUID ingredienteId, BigDecimal cantidad) {
	}

	private final JdbcClient jdbc;

	public RepositorioStock(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Suma cada cantidad, que puede ser negativa, y agrega su movimiento con lo que quedó. Junto con
	 * {@link #vender}, es el único lugar que cambia el stock. Los insumos ya están bloqueados; la fecha es la del
	 * cambio, no la del inicio de la transacción. Devuelve cómo quedó cada insumo.
	 */
	public List<StockCambiado.Estado> mover(UUID negocioId, Map<UUID, BigDecimal> cantidades, Origen o) {
		List<Map.Entry<UUID, BigDecimal>> filas = List.copyOf(cantidades.entrySet());
		return jdbc.sql("""
				with d as (
				    select * from unnest(cast(:ids as uuid[]), cast(:cantidades as numeric[])) as t (id, cantidad)),
				cambiado as (
				    update public.ingredientes i set stock_actual = i.stock_actual + d.cantidad
				    from d where i.id = d.id and i.negocio_id = :negocio
				    returning i.id, i.nombre, i.unidad_medida, i.stock_actual, i.stock_minimo, d.cantidad),
				movido as (
				    insert into public.movimientos_stock (negocio_id, ingrediente_id, comprobante_id, tipo_movimiento,
				        cantidad, stock_resultante, motivo, usuario_id, fecha)
				    select :negocio, id, cast(:comprobante as uuid), :tipo, cantidad, stock_actual, :motivo, :usuario,
				        clock_timestamp()
				    from cambiado)
				select id, nombre, unidad_medida, stock_actual, stock_minimo from cambiado""")
			.param("negocio", negocioId)
			.param("ids", filas.stream().map(f -> f.getKey().toString()).toArray(String[]::new))
			.param("cantidades", filas.stream().map(f -> f.getValue().toPlainString()).toArray(String[]::new))
			.param("comprobante", o.comprobanteId())
			.param("tipo", o.tipo().name())
			.param("motivo", o.motivo())
			.param("usuario", o.usuarioId())
			.query((rs, n) -> new StockCambiado.Estado(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("stock_actual"),
					rs.getBigDecimal("stock_minimo")))
			.list();
	}

	/**
	 * Descuenta las ventas, con un movimiento por cada una. Varias pueden usar el mismo insumo: van en el orden de
	 * la lista, separadas por un microsegundo para que se vean en ese orden.
	 */
	public void vender(UUID negocioId, List<Salida> salidas, UUID usuarioId) {
		jdbc.sql("""
				with d as (
				    select * from unnest(cast(:ventas as uuid[]), cast(:ids as uuid[]), cast(:cantidades as numeric[]))
				        with ordinality as t (venta, id, cantidad, orden)),
				cambiado as (
				    update public.ingredientes i set stock_actual = i.stock_actual - s.total
				    from (select id, sum(cantidad) as total from d group by id) s
				    where i.id = s.id and i.negocio_id = :negocio
				    returning i.id, i.stock_actual + s.total as antes)
				insert into public.movimientos_stock (negocio_id, ingrediente_id, venta_id, tipo_movimiento, cantidad,
				    stock_resultante, usuario_id, fecha)
				select :negocio, d.id, d.venta, 'SALIDA_VENTA', -d.cantidad,
				    c.antes - sum(d.cantidad) over (partition by d.id order by d.orden), :usuario,
				    statement_timestamp() + d.orden * interval '1 microsecond'
				from d join cambiado c on c.id = d.id""")
			.param("negocio", negocioId)
			.param("ventas", salidas.stream().map(s -> s.ventaId().toString()).toArray(String[]::new))
			.param("ids", salidas.stream().map(s -> s.ingredienteId().toString()).toArray(String[]::new))
			.param("cantidades", salidas.stream().map(s -> s.cantidad().toPlainString()).toArray(String[]::new))
			.param("usuario", usuarioId)
			.update();
	}

	/** Si algún insumo del negocio tuvo stock alguna vez. */
	public boolean hayMovimientos(UUID negocioId) {
		return jdbc.sql("select exists (select 1 from public.movimientos_stock where negocio_id = :negocio)")
			.param("negocio", negocioId)
			.query(Boolean.class)
			.single();
	}

	/** Lo que sumó el comprobante, por nombre; vacío si no movió el stock. */
	public List<StockDeCompra> entradas(UUID negocioId, UUID comprobanteId) {
		return jdbc.sql("""
				select i.id, i.nombre, i.unidad_medida, m.cantidad, i.stock_actual
				from public.movimientos_stock m join public.ingredientes i on i.id = m.ingrediente_id
				where m.negocio_id = :negocio and m.comprobante_id = :comprobante
				and m.tipo_movimiento = 'ENTRADA_COMPRA' order by i.nombre, i.id""")
			.param("negocio", negocioId)
			.param("comprobante", comprobanteId)
			.query((rs, n) -> new StockDeCompra(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("cantidad"),
					rs.getBigDecimal("stock_actual")))
			.list();
	}

	/** Del más nuevo al más viejo. */
	public List<MovimientoStock> movimientos(UUID negocioId, UUID ingredienteId, int limite, long desde) {
		return jdbc.sql("""
				select m.*, u.nombre as usuario, c.tipo as comprobante_tipo, c.numero_comprobante, p.razon_social,
				       v.fecha as dia, pl.nombre as plato
				from public.movimientos_stock m
				left join public.usuarios u on u.id = m.usuario_id
				left join public.comprobantes c on c.id = m.comprobante_id
				left join public.proveedores p on p.id = c.proveedor_id
				left join public.ventas v on v.id = m.venta_id
				left join public.platos pl on pl.id = v.plato_id
				where m.negocio_id = :negocio and m.ingrediente_id = :insumo
				order by m.fecha desc, m.id desc limit :limite offset :desde""")
			.param("negocio", negocioId)
			.param("insumo", ingredienteId)
			.param("limite", limite)
			.param("desde", desde)
			.query(RepositorioStock::fila)
			.list();
	}

	public int contar(UUID negocioId, UUID ingredienteId) {
		return jdbc.sql("""
				select count(*) from public.movimientos_stock
				where negocio_id = :negocio and ingrediente_id = :insumo""")
			.param("negocio", negocioId)
			.param("insumo", ingredienteId)
			.query(Integer.class)
			.single();
	}

	private static MovimientoStock fila(ResultSet rs, int n) throws SQLException {
		UUID comprobante = rs.getObject("comprobante_id", UUID.class);
		return new MovimientoStock(rs.getObject("fecha", OffsetDateTime.class).toInstant(),
				TipoMovimiento.valueOf(rs.getString("tipo_movimiento")), rs.getBigDecimal("cantidad"),
				rs.getBigDecimal("stock_resultante"), rs.getString("motivo"), rs.getString("usuario"),
				comprobante == null ? null
						: new MovimientoStock.Comprobante(comprobante, rs.getString("comprobante_tipo"),
								rs.getString("numero_comprobante"), rs.getString("razon_social")),
				rs.getString("plato") == null ? null
						: new MovimientoStock.Venta(rs.getString("plato"), rs.getObject("dia", LocalDate.class)));
	}

}
