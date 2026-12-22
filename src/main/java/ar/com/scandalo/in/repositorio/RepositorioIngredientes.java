package ar.com.scandalo.in.repositorio;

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

import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.in.dominio.Ingrediente;
import ar.com.scandalo.in.dominio.OrigenPrecio;
import ar.com.scandalo.in.dominio.Unidad;

/** INGREDIENTES e HISTORIAL_PRECIOS. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioIngredientes {

	/** Datos ya validados para guardar; el precio va aparte porque pasa por el historial (IN-2). */
	public record DatosGuardados(String nombre, Categoria categoria, Unidad unidad, BigDecimal stockMinimo,
			BigDecimal stockDeseado) {
	}

	private static final String SELECCION = """
			select i.id, i.nombre, i.categoria, i.unidad_medida, nullif(i.costo_unitario_actual, 0) as precio,
			       i.stock_minimo, i.stock_deseado_optimo,
			       (select max(h.fecha_registro) from public.historial_precios h
			        where h.ingrediente_id = i.id and not h.anulado) as actualizado,
			       (i.costo_unitario_actual > 0
			        or exists (select 1 from public.historial_precios h where h.ingrediente_id = i.id)
			        or exists (select 1 from public.plato_items p where p.ingrediente_id = i.id)) as unidad_fija
			from public.ingredientes i
			where i.negocio_id = :negocio""";

	/** Búsqueda por nombre y categoría sobre la tabla con alias i. */
	static final String FILTRO = """

			and (cast(:categoria as text) is null or i.categoria = :categoria)
			and strpos(%s, %s) > 0""".formatted(sinAcentos("i.nombre"), sinAcentos(":buscar"));

	private final JdbcClient jdbc;

	public RepositorioIngredientes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Página de ingredientes por nombre; {@code buscar} vacío y {@code categoria} null traen todos. */
	public List<Ingrediente> listar(UUID negocioId, String buscar, Categoria categoria, int limite, long desde) {
		return jdbc
			.sql(SELECCION + FILTRO + " order by " + sinAcentos("i.nombre") + ", i.id limit :limite offset :desde")
			.param("negocio", negocioId)
			.param("buscar", buscar)
			.param("categoria", categoria == null ? null : categoria.name())
			.param("limite", limite)
			.param("desde", desde)
			.query(RepositorioIngredientes::fila)
			.list();
	}

	public int contar(UUID negocioId, String buscar, Categoria categoria) {
		return jdbc.sql("select count(*) from public.ingredientes i where i.negocio_id = :negocio" + FILTRO)
			.param("negocio", negocioId)
			.param("buscar", buscar)
			.param("categoria", categoria == null ? null : categoria.name())
			.query(Integer.class)
			.single();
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
			.param("categoria", d.categoria().name())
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
			.param("categoria", d.categoria().name())
			.param("unidad", d.unidad().name())
			.param("minimo", d.stockMinimo())
			.param("deseado", d.stockDeseado())
			.update();
	}

	/**
	 * Cambia el costo vigente y agrega el precio al historial (IN-2). La fecha es la del cambio y no la del
	 * inicio de la transacción: así el último renglón siempre es el costo vigente. {@code comprobanteId} es
	 * null en un ajuste manual.
	 */
	public void registrarPrecio(UUID negocioId, UUID id, BigDecimal precio, OrigenPrecio origen, UUID usuarioId,
			UUID comprobanteId) {
		jdbc.sql("""
				with cambiado as (
				    update public.ingredientes set costo_unitario_actual = :precio
				    where negocio_id = :negocio and id = :id
				    returning id)
				insert into public.historial_precios
				    (ingrediente_id, precio_unitario, origen, usuario_id, comprobante_id, fecha_registro)
				select id, :precio, :origen, :usuario, cast(:comprobante as uuid), clock_timestamp() from cambiado""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("precio", precio)
			.param("origen", origen.name())
			.param("usuario", usuarioId)
			.param("comprobante", comprobanteId)
			.update();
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

	/** Borra el ingrediente con sus ajustes manuales y su relación con proveedores. */
	public void eliminar(UUID negocioId, UUID id) {
		for (String tabla : List.of("historial_precios", "proveedores_ingredientes")) {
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
		return new Ingrediente(rs.getObject("id", UUID.class), rs.getString("nombre"),
				Categoria.valueOf(rs.getString("categoria")), Unidad.valueOf(rs.getString("unidad_medida")),
				rs.getBigDecimal("precio"), rs.getBigDecimal("stock_minimo"), rs.getBigDecimal("stock_deseado_optimo"),
				actualizado == null ? null : actualizado.toInstant(), rs.getBoolean("unidad_fija"));
	}

}
