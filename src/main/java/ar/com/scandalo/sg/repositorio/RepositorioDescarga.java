package ar.com.scandalo.sg.repositorio;

import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Información de un negocio para llevársela en planillas (SG-7). Los nombres de columna son los encabezados. */
@Repository
public class RepositorioDescarga {

	/** Una planilla: encabezados y filas; los números vienen como BigDecimal o Integer. */
	public record Planilla(List<String> encabezados, List<List<Object>> filas) {
	}

	private static final Map<String, String> CONSULTAS = new LinkedHashMap<>();
	static {
		CONSULTAS.put("insumos", """
				select i.nombre as "Insumo", i.categoria as "Categoría", %s as "Unidad",
				       i.costo_unitario_actual as "Precio actual", %s as "Stock actual",
				       i.stock_minimo as "Stock mínimo", i.stock_deseado_optimo as "Stock deseado"
				from public.ingredientes i where i.negocio_id = :n order by i.nombre""".formatted(unidad("i.unidad_medida"),
				// Sin movimientos no se sabe cuánto hay: la celda queda vacía.
				"""
						case when exists (select 1 from public.movimientos_stock m
						    where m.negocio_id = i.negocio_id and m.ingrediente_id = i.id) then i.stock_actual end"""));
		CONSULTAS.put("precios", """
				select i.nombre as "Insumo", %s as "Fecha", h.precio_unitario as "Precio", %s as "Origen",
				       c.numero_comprobante as "Comprobante", case when h.anulado then 'Sí' else 'No' end as "Anulado"
				from public.historial_precios h join public.ingredientes i on i.id = h.ingrediente_id
				left join public.comprobantes c on c.id = h.comprobante_id
				where i.negocio_id = :n order by i.nombre, h.fecha_registro, h.id"""
			.formatted(momento("h.fecha_registro"), legible("h.origen")));
		CONSULTAS.put("proveedores", """
				select p.razon_social as "Proveedor", p.cuit as "CUIT", p.telefono_whatsapp as "WhatsApp",
				       p.email_pedidos as "Correo de pedidos", p.rubro as "Rubro", p.observaciones as "Observaciones",
				       case when p.activo then 'Sí' else 'No' end as "Activo",
				       (select string_agg(i.nombre, ', ' order by i.nombre) from public.proveedores_ingredientes pi
				        join public.ingredientes i on i.id = pi.ingrediente_id
				        where pi.proveedor_id = p.id and pi.activo) as "Insumos"
				from public.proveedores p where p.negocio_id = :n order by p.razon_social, p.id""");
		CONSULTAS.put("platos", """
				select p.nombre as "Plato", %s as "Categoría", case when p.activo then 'Sí' else 'No' end as "Activo",
				       p.rendimiento_porciones as "Porciones",
				       round(p.costo_base_calculado / p.rendimiento_porciones, 2) as "Costo por porción",
				       p.margen_objetivo_pct as "Margen objetivo (%%)", p.precio_venta_sugerido as "Precio sugerido",
				       p.precio_carta as "Precio de carta"
				from public.platos p where p.negocio_id = :n order by p.nombre""".formatted(legible("p.categoria")));
		CONSULTAS.put("recetas", """
				select p.nombre as "Plato", i.nombre as "Insumo", r.cantidad_bruta as "Cantidad", %s as "Unidad",
				       r.porcentaje_merma as "Merma (%%)", r.costo_calculado_item as "Costo"
				from public.plato_items r join public.platos p on p.id = r.plato_id
				join public.ingredientes i on i.id = r.ingrediente_id
				where p.negocio_id = :n order by p.nombre, i.nombre, r.id""".formatted(unidad("r.unidad")));
		CONSULTAS.put("comprobantes", """
				select %s as "Tipo", c.numero_comprobante as "Número", p.razon_social as "Proveedor",
				       to_char(c.fecha_emision, 'DD/MM/YYYY') as "Fecha", c.monto_total as "Total", %s as "Estado",
				       %s as "Cargado"
				from public.comprobantes c left join public.proveedores p on p.id = c.proveedor_id
				where c.negocio_id = :n order by c.created_at, c.id"""
			.formatted(legible("c.tipo"), legible("c.estado"), momento("c.created_at")));
		CONSULTAS.put("renglones", """
				select c.numero_comprobante as "Comprobante", p.razon_social as "Proveedor",
				       r.descripcion as "Descripción", i.nombre as "Insumo", r.cantidad as "Cantidad", %s as "Unidad",
				       r.precio_unitario as "Precio unitario", r.subtotal as "Subtotal",
				       case when r.excluido then 'Sí' else 'No' end as "Excluido"
				from public.comprobante_items r join public.comprobantes c on c.id = r.comprobante_id
				left join public.proveedores p on p.id = c.proveedor_id
				left join public.ingredientes i on i.id = r.ingrediente_id
				where c.negocio_id = :n order by c.created_at, c.id, r.id""".formatted(unidad("r.unidad")));
		CONSULTAS.put("pedidos", """
				select p.razon_social as "Proveedor",
				       case o.estado when 'COMPLETADO' then 'Recibido' when 'ENVIADO' then 'Enviado' else 'Borrador' end
				           as "Estado",
				       %s as "Creado", %s as "Enviado",
				       case o.canal_envio when 'EMAIL' then 'Correo' when 'WHATSAPP' then 'WhatsApp' end as "Canal",
				       %s as "Recibido", i.nombre as "Insumo", r.cantidad_solicitada as "Cantidad pedida",
				       r.cantidad_recibida as "Cantidad recibida", %s as "Unidad",
				       r.precio_unitario_estimado as "Precio estimado"
				from public.pedido_items r join public.pedidos_proveedor o on o.id = r.pedido_id
				join public.proveedores p on p.id = o.proveedor_id
				join public.ingredientes i on i.id = r.ingrediente_id
				where o.negocio_id = :n order by o.created_at, o.id, i.nombre""".formatted(momento("o.created_at"),
				momento("o.fecha_envio"), momento("o.fecha_recepcion"), unidad("i.unidad_medida")));
	}

	private final JdbcClient jdbc;

	public RepositorioDescarga(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Por nombre de planilla. */
	public Map<String, Planilla> planillas(UUID negocio) {
		Map<String, Planilla> todas = new LinkedHashMap<>();
		CONSULTAS.forEach((nombre, sql) -> todas.put(nombre,
				jdbc.sql(sql).param("n", negocio).query(RepositorioDescarga::planilla)));
		return todas;
	}

	private static Planilla planilla(ResultSet rs) throws SQLException {
		ResultSetMetaData columnas = rs.getMetaData();
		List<String> encabezados = new ArrayList<>();
		for (int i = 1; i <= columnas.getColumnCount(); i++) {
			encabezados.add(columnas.getColumnLabel(i));
		}
		List<List<Object>> filas = new ArrayList<>();
		while (rs.next()) {
			List<Object> fila = new ArrayList<>();
			for (int i = 1; i <= encabezados.size(); i++) {
				fila.add(rs.getObject(i));
			}
			filas.add(fila);
		}
		return new Planilla(encabezados, filas);
	}

	/** POR_REVISAR → «Por revisar». */
	private static String legible(String codigo) {
		return "left(%1$s, 1) || lower(replace(substr(%1$s, 2), '_', ' '))".formatted(codigo);
	}

	private static String unidad(String codigo) {
		return "case when %1$s = 'L' then 'L' else lower(%1$s) end".formatted(codigo);
	}

	private static String momento(String fecha) {
		return "to_char(%s at time zone 'America/Argentina/Buenos_Aires', 'DD/MM/YYYY HH24:MI')".formatted(fecha);
	}

}
