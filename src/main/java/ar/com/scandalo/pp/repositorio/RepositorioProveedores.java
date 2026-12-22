package ar.com.scandalo.pp.repositorio;

import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.pp.dominio.Proveedor;

/** PROVEEDORES y PROVEEDORES_INGREDIENTES. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioProveedores {

	/** Datos ya validados para guardar. */
	public record DatosGuardados(String razonSocial, String cuit, String telefono, String email, String rubro,
			String observaciones) {
	}

	/** Filtros ya validados; {@code activo} null trae todos y {@code cuit} vacío no busca por CUIT. */
	public record Filtro(String texto, String cuit, Boolean activo) {
	}

	public record Renglon(Proveedor proveedor, int insumos, LocalDate ultimaCompra) {
	}

	public record Totales(int total, int activos) {
	}

	public record InsumoProvisto(UUID id, String nombre) {
	}

	public record Opcion(UUID id, String razonSocial, String cuit) {
	}

	public record Comprobante(String tipo, String numero, LocalDate fecha, BigDecimal total) {
	}

	public record Compras(UUID id, String razonSocial, BigDecimal total) {
	}

	private static final String COLUMNAS = """
			p.id, p.razon_social, p.cuit, p.telefono_whatsapp, p.email_pedidos, p.rubro, p.observaciones, p.activo""";

	private static final String FILTRO = """

			where p.negocio_id = :negocio
			and (cast(:activo as boolean) is null or p.activo = :activo)
			and (strpos(%s, %s) > 0
			     or (:cuit <> '' and strpos(replace(p.cuit, '-', ''), :cuit) > 0))"""
		.formatted(sinAcentos("p.razon_social"), sinAcentos(":texto"));

	private final JdbcClient jdbc;

	public RepositorioProveedores(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public List<Renglon> listar(UUID negocioId, Filtro f, int limite, long desde) {
		return filtrar("select " + COLUMNAS + """
				,
				       (select count(*) from public.proveedores_ingredientes pi
				        where pi.proveedor_id = p.id and pi.activo) as insumos,
				       (select max(c.fecha_emision) from public.comprobantes c
				        where c.negocio_id = p.negocio_id and c.proveedor_id = p.id
				        and c.estado = 'CONFIRMADO') as ultima_compra
				from public.proveedores p""" + FILTRO + " order by " + sinAcentos("p.razon_social")
				+ ", p.id limit :limite offset :desde", negocioId, f)
			.param("limite", limite)
			.param("desde", desde)
			.query((rs, i) -> new Renglon(fila(rs, i), rs.getInt("insumos"),
					rs.getObject("ultima_compra", LocalDate.class)))
			.list();
	}

	public int contar(UUID negocioId, Filtro f) {
		return filtrar("select count(*) from public.proveedores p" + FILTRO, negocioId, f).query(Integer.class)
			.single();
	}

	/** Totales del negocio, sin filtros. */
	public Totales totales(UUID negocioId) {
		return jdbc.sql("""
				select count(*) as total, count(*) filter (where activo) as activos
				from public.proveedores where negocio_id = :negocio""")
			.param("negocio", negocioId)
			.query((rs, i) -> new Totales(rs.getInt("total"), rs.getInt("activos")))
			.single();
	}

	/** Los activos, para elegir uno en un desplegable. */
	public List<Opcion> activos(UUID negocioId) {
		return jdbc.sql("select id, razon_social, cuit from public.proveedores where negocio_id = :negocio and activo order by "
				+ sinAcentos("razon_social") + ", id")
			.param("negocio", negocioId)
			.query((rs, i) -> new Opcion(rs.getObject("id", UUID.class), rs.getString("razon_social"),
					rs.getString("cuit")))
			.list();
	}

	public Optional<Proveedor> buscar(UUID negocioId, UUID id) {
		return uno(negocioId, id, "");
	}

	/** Trae el proveedor y bloquea su fila hasta el final de la transacción. */
	public Optional<Proveedor> bloquear(UUID negocioId, UUID id) {
		return uno(negocioId, id, " for update");
	}

	/** El que tiene ese CUIT, esté activo o no. */
	public Optional<Proveedor> porCuit(UUID negocioId, String cuit) {
		return jdbc
			.sql("select " + COLUMNAS + " from public.proveedores p where p.negocio_id = :negocio and p.cuit = :cuit")
			.param("negocio", negocioId)
			.param("cuit", cuit)
			.query(RepositorioProveedores::fila)
			.optional();
	}

	/** Razón social de otro proveedor del negocio con ese CUIT. */
	public Optional<String> conCuit(UUID negocioId, String cuit, UUID excepto) {
		return jdbc.sql("""
				select razon_social from public.proveedores
				where negocio_id = :negocio and cuit = :cuit and id is distinct from cast(:excepto as uuid)""")
			.param("negocio", negocioId)
			.param("cuit", cuit)
			.param("excepto", excepto)
			.query(String.class)
			.optional();
	}

	public UUID insertar(UUID negocioId, DatosGuardados d) {
		return guardar("""
				insert into public.proveedores
				    (negocio_id, razon_social, cuit, telefono_whatsapp, email_pedidos, rubro, observaciones)
				values (:negocio, :razon, :cuit, :telefono, :email, :rubro, :observaciones)
				returning id""", negocioId, d).query(UUID.class).single();
	}

	public void modificar(UUID negocioId, UUID id, DatosGuardados d) {
		guardar("""
				update public.proveedores
				set razon_social = :razon, cuit = :cuit, telefono_whatsapp = :telefono, email_pedidos = :email,
				    rubro = :rubro, observaciones = :observaciones
				where negocio_id = :negocio and id = :id""", negocioId, d).param("id", id).update();
	}

	/** Devuelve si el proveedor existe en el negocio. */
	public boolean cambiarEstado(UUID negocioId, UUID id, boolean activo) {
		return jdbc.sql("update public.proveedores set activo = :activo where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.param("activo", activo)
			.update() == 1;
	}

	/** Con comprobantes en cualquier estado o pedidos no se puede eliminar (PP-1). */
	public boolean enUso(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select exists (select 1 from public.comprobantes where negocio_id = :negocio and proveedor_id = :id)
				or exists (select 1 from public.pedidos_proveedor where negocio_id = :negocio and proveedor_id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(Boolean.class)
			.single();
	}

	public void eliminar(UUID negocioId, UUID id) {
		for (String sql : List.of("""
				delete from public.proveedores_ingredientes where proveedor_id in
				(select p.id from public.proveedores p where p.negocio_id = :negocio and p.id = :id)""",
				"delete from public.proveedores where negocio_id = :negocio and id = :id")) {
			jdbc.sql(sql).param("negocio", negocioId).param("id", id).update();
		}
	}

	public List<InsumoProvisto> insumos(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select i.id, i.nombre from public.proveedores_ingredientes pi
				join public.ingredientes i on i.id = pi.ingrediente_id
				where i.negocio_id = :negocio and pi.proveedor_id = :id and pi.activo
				order by """ + " " + sinAcentos("i.nombre"))
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, i) -> new InsumoProvisto(rs.getObject("id", UUID.class), rs.getString("nombre")))
			.list();
	}

	/** Deja activos solo esos insumos; los demás quedan inactivos y no se borran (PP-2). */
	public void guardarInsumos(UUID negocioId, UUID id, Collection<UUID> insumos) {
		jdbc.sql("""
				update public.proveedores_ingredientes set activo = false where proveedor_id in
				(select p.id from public.proveedores p where p.negocio_id = :negocio and p.id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
		agregarInsumos(negocioId, id, insumos);
	}

	/** Suma insumos a los que vende el proveedor, sin tocar los demás (PP-2). */
	public void agregarInsumos(UUID negocioId, UUID id, Collection<UUID> insumos) {
		if (insumos.isEmpty()) {
			return;
		}
		jdbc.sql("""
				insert into public.proveedores_ingredientes (proveedor_id, ingrediente_id)
				select p.id, i.id from public.proveedores p
				join public.ingredientes i on i.negocio_id = p.negocio_id
				where p.negocio_id = :negocio and p.id = :id and i.id in (:insumos)
				on conflict (proveedor_id, ingrediente_id) do update set activo = true""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("insumos", insumos)
			.update();
	}

	public List<Comprobante> ultimosComprobantes(UUID negocioId, UUID id, int limite) {
		return jdbc.sql("""
				select tipo, numero_comprobante, fecha_emision, monto_total from public.comprobantes
				where negocio_id = :negocio and proveedor_id = :id and estado = 'CONFIRMADO'
				order by fecha_emision desc, created_at desc limit :limite""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("limite", limite)
			.query((rs, i) -> new Comprobante(rs.getString("tipo"), rs.getString("numero_comprobante"),
					rs.getObject("fecha_emision", LocalDate.class), rs.getBigDecimal("monto_total")))
			.list();
	}

	/** Proveedores con más compras en facturas confirmadas desde esa fecha. */
	public List<Compras> compras(UUID negocioId, LocalDate desde, int limite) {
		return jdbc.sql("""
				select p.id, p.razon_social, sum(c.monto_total) as total
				from public.comprobantes c join public.proveedores p on p.id = c.proveedor_id
				where c.negocio_id = :negocio and c.estado = 'CONFIRMADO' and c.tipo = 'FACTURA'
				and c.fecha_emision >= :desde
				group by p.id, p.razon_social
				having sum(c.monto_total) > 0
				order by total desc, p.razon_social limit :limite""")
			.param("negocio", negocioId)
			.param("desde", desde)
			.param("limite", limite)
			.query((rs, i) -> new Compras(rs.getObject("id", UUID.class), rs.getString("razon_social"),
					rs.getBigDecimal("total")))
			.list();
	}

	private Optional<Proveedor> uno(UUID negocioId, UUID id, String bloqueo) {
		return jdbc
			.sql("select " + COLUMNAS + " from public.proveedores p where p.negocio_id = :negocio and p.id = :id"
					+ bloqueo)
			.param("negocio", negocioId)
			.param("id", id)
			.query(RepositorioProveedores::fila)
			.optional();
	}

	private JdbcClient.StatementSpec filtrar(String sql, UUID negocioId, Filtro f) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("texto", f.texto())
			.param("cuit", f.cuit())
			.param("activo", f.activo());
	}

	private JdbcClient.StatementSpec guardar(String sql, UUID negocioId, DatosGuardados d) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("razon", d.razonSocial())
			.param("cuit", d.cuit())
			.param("telefono", d.telefono())
			.param("email", d.email())
			.param("rubro", d.rubro())
			.param("observaciones", d.observaciones());
	}

	private static Proveedor fila(ResultSet rs, int i) throws SQLException {
		return new Proveedor(rs.getObject("id", UUID.class), rs.getString("razon_social"), rs.getString("cuit"),
				rs.getString("telefono_whatsapp"), rs.getString("email_pedidos"), rs.getString("rubro"),
				rs.getString("observaciones"), rs.getBoolean("activo"));
	}

}
