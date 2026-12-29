package ar.com.scandalo.in.repositorio;

import static ar.com.scandalo.comun.repositorio.Columnas.textos;
import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.PrecioDeCompra;
import ar.com.scandalo.in.dominio.Unidad;

/** INGREDIENTES e HISTORIAL_PRECIOS. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioIngredientes {

	/** Datos ya validados para guardar; el precio va aparte porque pasa por el historial (IN-2). */
	public record DatosGuardados(String nombre, String categoria, Unidad unidad, BigDecimal stockMinimo,
			BigDecimal stockDeseado) {
	}

	/** Precio ya validado que pasa a ser el costo vigente. */
	public record PrecioNuevo(UUID insumoId, BigDecimal precio) {
	}

	/** Lo que tiene un insumo al bloquearlo; {@code precio} null es sin precio y {@code stock} es 0 sin registrar. */
	public record Vigente(UUID id, String nombre, Unidad unidad, BigDecimal precio, BigDecimal stock) {
	}

	/** Insumo de un comprobante y lo que ese comprobante le sumó al stock; null si no lo movió. */
	public record Comprado(Vigente insumo, BigDecimal sumado) {
	}

	private static final String VIGENTE = "id, nombre, unidad_medida, nullif(costo_unitario_actual, 0) as precio, stock_actual";

	private static final String SELECCION = """
			select i.id, i.nombre, i.categoria, i.unidad_medida, nullif(i.costo_unitario_actual, 0) as precio,
			       i.stock_minimo, i.stock_deseado_optimo,
			       (select max(h.fecha_registro) from public.historial_precios h
			        where h.ingrediente_id = i.id and not h.anulado) as actualizado,
			       (i.costo_unitario_actual > 0
			        or exists (select 1 from public.historial_precios h where h.ingrediente_id = i.id)
			        or exists (select 1 from public.plato_items p where p.ingrediente_id = i.id)
			        or exists (select 1 from public.pedido_items p where p.ingrediente_id = i.id)) as unidad_fija,
			       i.stock_actual,
			       (select max(m.fecha) from public.movimientos_stock m
			        where m.negocio_id = i.negocio_id and m.ingrediente_id = i.id) as movido
			from public.ingredientes i
			where i.negocio_id = :negocio""";

	/** Búsqueda por nombre y categoría sobre la tabla con alias i. */
	static final String FILTRO = """

			and (cast(:categoria as text) is null or i.categoria = :categoria)
			and strpos(%s, %s) > 0""".formatted(sinAcentos("i.nombre"), sinAcentos(":buscar"));

	/** Solo los que están debajo de su mínimo, si {@code bajo}; uno sin movimientos no cuenta (AN-1). */
	private static final String STOCK_BAJO = """

			and (not :bajo or i.stock_actual < i.stock_minimo and exists (select 1 from public.movimientos_stock m
			    where m.negocio_id = i.negocio_id and m.ingrediente_id = i.id))""";

	private static final String PRECIOS_DE = """
			select i.id, i.nombre, i.unidad_medida, h.precio_unitario,
			       nullif(i.costo_unitario_actual, 0) as vigente,
			       nullif(case when ultimo.comprobante_id = h.comprobante_id
			                        and ultimo.precio_unitario = i.costo_unitario_actual
			                   then coalesce(anterior.precio_unitario, 0)
			                   else i.costo_unitario_actual end, 0) as al_anular
			from public.historial_precios h join public.ingredientes i on i.id = h.ingrediente_id
			left join lateral (select u.comprobante_id, u.precio_unitario from public.historial_precios u
			    where u.ingrediente_id = i.id and not u.anulado
			    order by u.fecha_registro desc, u.id desc limit 1) ultimo on true
			left join lateral (select a.precio_unitario from public.historial_precios a
			    where a.ingrediente_id = i.id and not a.anulado
			    and a.comprobante_id is distinct from h.comprobante_id
			    order by a.fecha_registro desc, a.id desc limit 1) anterior on true
			where i.negocio_id = :negocio and h.comprobante_id = :comprobante""";

	private final JdbcClient jdbc;

	public RepositorioIngredientes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Página de ingredientes por nombre; {@code buscar} vacío y {@code categoria} null traen todos. */
	public List<Ingrediente> listar(UUID negocioId, String buscar, String categoria, boolean bajo, int limite,
			long desde) {
		return jdbc
			.sql(SELECCION + FILTRO + STOCK_BAJO + " order by " + sinAcentos("i.nombre") + ", i.id limit :limite offset :desde")
			.param("negocio", negocioId)
			.param("buscar", buscar)
			.param("categoria", categoria)
			.param("bajo", bajo)
			.param("limite", limite)
			.param("desde", desde)
			.query(RepositorioIngredientes::fila)
			.list();
	}

	public int contar(UUID negocioId, String buscar, String categoria, boolean bajo) {
		return jdbc
			.sql("select count(*) from public.ingredientes i where i.negocio_id = :negocio" + FILTRO + STOCK_BAJO)
			.param("negocio", negocioId)
			.param("buscar", buscar)
			.param("categoria", categoria)
			.param("bajo", bajo)
			.query(Integer.class)
			.single();
	}

	/** Categorías en uso en el negocio: códigos de base y nombres propios. */
	public List<String> categorias(UUID negocioId) {
		return jdbc.sql("select distinct categoria from public.ingredientes where negocio_id = :negocio order by 1")
			.param("negocio", negocioId)
			.query(String.class)
			.list();
	}

	/** Los ingredientes pedidos que son del negocio, en cualquier orden. */
	public List<Ingrediente> buscar(UUID negocioId, Collection<UUID> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return jdbc.sql(SELECCION + " and i.id in (:ids)")
			.param("negocio", negocioId)
			.param("ids", ids)
			.query(RepositorioIngredientes::fila)
			.list();
	}

	/** Trae el ingrediente y bloquea su fila hasta el final de la transacción. */
	public Optional<Ingrediente> bloquear(UUID negocioId, UUID id) {
		return jdbc.sql(SELECCION + " and i.id = :id for update of i")
			.param("negocio", negocioId)
			.param("id", id)
			.query(RepositorioIngredientes::fila)
			.optional();
	}

	/**
	 * Bloquea varios hasta el final de la transacción, siempre en el mismo orden: así dos operaciones no se traban.
	 * Devuelve lo que dejó quien los tenía bloqueados; solo columnas de la fila, porque una subconsulta vería lo de
	 * antes de esperar.
	 */
	public List<Vigente> bloquear(UUID negocioId, Collection<UUID> ids) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("select " + VIGENTE + """

				from public.ingredientes where negocio_id = :negocio and id in (:ids) order by id for update""")
			.param("negocio", negocioId)
			.param("ids", ids)
			.query((rs, n) -> vigente(rs))
			.list();
	}

	/**
	 * Igual que {@link #bloquear(UUID, Collection)}, con los insumos a los que un comprobante ya bloqueado les dio
	 * precio o stock. Lo que sumó sí puede ir en una subconsulta: sus entradas no cambian después de confirmarlo.
	 */
	public List<Comprado> bloquearLosDe(UUID negocioId, UUID comprobanteId) {
		return jdbc.sql("select " + VIGENTE + """
				,
				       (select sum(m.cantidad) from public.movimientos_stock m
				        where m.negocio_id = :negocio and m.comprobante_id = :comprobante
				        and m.ingrediente_id = i.id and m.tipo_movimiento = 'ENTRADA_COMPRA') as sumado
				from public.ingredientes i where negocio_id = :negocio and id in
				    (select ingrediente_id from public.historial_precios where comprobante_id = :comprobante
				     union select ingrediente_id from public.movimientos_stock
				        where negocio_id = :negocio and comprobante_id = :comprobante)
				order by id for update""")
			.param("negocio", negocioId)
			.param("comprobante", comprobanteId)
			.query((rs, n) -> new Comprado(vigente(rs), rs.getBigDecimal("sumado")))
			.list();
	}

	private static Vigente vigente(ResultSet rs) throws SQLException {
		return new Vigente(rs.getObject("id", UUID.class), rs.getString("nombre"),
				Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("precio"),
				rs.getBigDecimal("stock_actual"));
	}

	/** Si otro ingrediente del negocio tiene ese nombre, sin distinguir mayúsculas ni acentos. */
	public boolean existeNombre(UUID negocioId, String nombre, UUID excepto) {
		return jdbc.sql("""
				select exists (select 1 from public.ingredientes i
				where i.negocio_id = :negocio and i.id is distinct from cast(:excepto as uuid)
				and %s = %s)""".formatted(sinAcentos("i.nombre"), sinAcentos(":nombre")))
			.param("negocio", negocioId)
			.param("excepto", excepto)
			.param("nombre", nombre)
			.query(Boolean.class)
			.single();
	}

	public UUID insertar(UUID negocioId, DatosGuardados d) {
		return jdbc.sql("""
				insert into public.ingredientes
				    (negocio_id, nombre, categoria, unidad_medida, stock_minimo, stock_deseado_optimo)
				values (:negocio, :nombre, :categoria, :unidad, :minimo, :deseado)
				returning id""")
			.param("negocio", negocioId)
			.param("nombre", d.nombre())
			.param("categoria", d.categoria())
			.param("unidad", d.unidad().name())
			.param("minimo", d.stockMinimo())
			.param("deseado", d.stockDeseado())
			.query(UUID.class)
			.single();
	}

	public void modificar(UUID negocioId, UUID id, DatosGuardados d) {
		jdbc.sql("""
				update public.ingredientes
				set nombre = :nombre, categoria = :categoria, unidad_medida = :unidad,
				    stock_minimo = :minimo, stock_deseado_optimo = :deseado
				where negocio_id = :negocio and id = :id""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("nombre", d.nombre())
			.param("categoria", d.categoria())
			.param("unidad", d.unidad().name())
			.param("minimo", d.stockMinimo())
			.param("deseado", d.stockDeseado())
			.update();
	}

	/**
	 * Cambia el costo vigente y agrega los precios al historial, en el orden de la lista (IN-2). Si un insumo viene
	 * más de una vez, queda el último. La fecha es la del cambio y no la del inicio de la transacción, con un
	 * microsegundo entre cada uno: así el último renglón siempre es el costo vigente. {@code comprobanteId} es null
	 * en un ajuste manual.
	 */
	public void registrarPrecios(UUID negocioId, List<PrecioNuevo> precios, OrigenPrecio origen, UUID usuarioId,
			UUID comprobanteId) {
		jdbc.sql("""
				with d as (
				    select * from unnest(cast(:ids as uuid[]), cast(:precios as numeric[]))
				        with ordinality as t (id, precio, orden)),
				cambiado as (
				    update public.ingredientes i set costo_unitario_actual = u.precio
				    from (select distinct on (id) id, precio from d order by id, orden desc) u
				    where i.negocio_id = :negocio and i.id = u.id
				    returning i.id)
				insert into public.historial_precios
				    (ingrediente_id, precio_unitario, origen, usuario_id, comprobante_id, fecha_registro)
				select d.id, d.precio, :origen, :usuario, cast(:comprobante as uuid),
				    clock_timestamp() + d.orden * interval '1 microsecond'
				from d join cambiado c on c.id = d.id order by d.orden""")
			.param("negocio", negocioId)
			.param("ids", textos(precios, PrecioNuevo::insumoId))
			.param("precios", textos(precios, PrecioNuevo::precio))
			.param("origen", origen.name())
			.param("usuario", usuarioId)
			.param("comprobante", comprobanteId)
			.update();
	}

	/**
	 * Precios que dejó un comprobante y a cuál vuelve cada insumo si se anula (ID-5). Solo vuelve si su costo
	 * vigente salió de ese comprobante: con un precio posterior queda como está. Después de anularlo, los dos
	 * valores son iguales.
	 */
	public List<PrecioDeCompra> preciosDe(UUID negocioId, UUID comprobanteId) {
		return precios(PRECIOS_DE + " order by i.nombre, i.id", negocioId, comprobanteId);
	}

	/**
	 * Los precios del comprobante dejan de contar, pero no se borran (RNF-12), y cada insumo vuelve al costo que dice
	 * {@link #preciosDe}, sin agregar otro renglón. Los insumos ya están bloqueados. Devuelve lo que había antes.
	 */
	public List<PrecioDeCompra> anularPrecios(UUID negocioId, UUID comprobanteId) {
		return precios("""
				with precios as (%s),
				anulados as (
				    update public.historial_precios h set anulado = true from precios p
				    where h.comprobante_id = :comprobante and h.ingrediente_id = p.id),
				vueltos as (
				    update public.ingredientes i set costo_unitario_actual = coalesce(p.al_anular, 0) from precios p
				    where i.negocio_id = :negocio and i.id = p.id and p.al_anular is distinct from p.vigente)
				select * from precios""".formatted(PRECIOS_DE), negocioId, comprobanteId);
	}

	private List<PrecioDeCompra> precios(String sql, UUID negocioId, UUID comprobanteId) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("comprobante", comprobanteId)
			.query((rs, n) -> new PrecioDeCompra(rs.getObject("id", UUID.class), rs.getString("nombre"),
					Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("precio_unitario"),
					rs.getBigDecimal("vigente"), rs.getBigDecimal("al_anular")))
			.list();
	}

	/** Platos que usan el ingrediente, por nombre (IN-1). */
	public List<String> platosQueLoUsan(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select p.nombre from public.platos p
				where p.negocio_id = :negocio
				and exists (select 1 from public.plato_items pi where pi.plato_id = p.id and pi.ingrediente_id = :id)
				order by p.nombre""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(String.class)
			.list();
	}

	public boolean tieneCompras(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select exists (select 1 from public.comprobante_items ci
				join public.comprobantes c on c.id = ci.comprobante_id
				where c.negocio_id = :negocio and ci.ingrediente_id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(Boolean.class)
			.single();
	}

	/** Si está en algún pedido, aunque sea un borrador. */
	public boolean tienePedidos(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select exists (select 1 from public.pedido_items i join public.pedidos_proveedor p on p.id = i.pedido_id
				where p.negocio_id = :negocio and i.ingrediente_id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(Boolean.class)
			.single();
	}

	/** Borra el ingrediente con sus ajustes manuales, su stock inicial y su relación con proveedores. */
	public void eliminar(UUID negocioId, UUID id) {
		for (String tabla : List.of("historial_precios", "proveedores_ingredientes", "movimientos_stock")) {
			jdbc.sql("""
					delete from public.%s where ingrediente_id in
					(select i.id from public.ingredientes i where i.negocio_id = :negocio and i.id = :id)"""
				.formatted(tabla)).param("negocio", negocioId).param("id", id).update();
		}
		jdbc.sql("delete from public.ingredientes where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
	}

	private static Ingrediente fila(ResultSet rs, int i) throws SQLException {
		OffsetDateTime actualizado = rs.getObject("actualizado", OffsetDateTime.class);
		OffsetDateTime movido = rs.getObject("movido", OffsetDateTime.class);
		return new Ingrediente(rs.getObject("id", UUID.class), rs.getString("nombre"),
				rs.getString("categoria"), Unidad.valueOf(rs.getString("unidad_medida")),
				rs.getBigDecimal("precio"), rs.getBigDecimal("stock_minimo"), rs.getBigDecimal("stock_deseado_optimo"),
				actualizado == null ? null : actualizado.toInstant(), rs.getBoolean("unidad_fija"),
				movido == null ? null : rs.getBigDecimal("stock_actual"), movido == null ? null : movido.toInstant());
	}

}
