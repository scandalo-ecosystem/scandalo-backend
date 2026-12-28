package ar.com.scandalo.pc.repositorio;

import static ar.com.scandalo.comun.repositorio.Columnas.textos;
import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.dominio.Escandallo;
import ar.com.scandalo.pc.dominio.InsumoUsado;
import ar.com.scandalo.pc.dominio.ItemReceta;
import ar.com.scandalo.pc.dominio.Margen;
import ar.com.scandalo.pc.dominio.Plato;

/** PLATOS, PLATO_ITEMS e HISTORIAL_COSTOS_PLATO. Todo método filtra por negocio (RNF-05). */
@Repository
public class RepositorioPlatos {

	/** Los que ordenan por margen dejan solo los platos que tienen costo y precio de carta. */
	public enum Orden {

		NOMBRE(""), MARGEN_ASC(MARGEN + ", "), MARGEN_DESC(MARGEN + " desc, ");

		private final String sql;

		Orden(String sql) {
			this.sql = sql;
		}

	}

	/** Filtros de la lista; null no filtra. */
	public record Filtro(String buscar, CategoriaPlato categoria, Boolean activo, UUID insumo, Orden orden) {
	}

	/**
	 * {@code costoPorPorcion} es null sin receta o si a un insumo le falta el precio; {@code margen}, si falta
	 * el costo o el precio de carta.
	 */
	public record Tarjeta(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String rutaFoto,
			BigDecimal costoPorPorcion, boolean conReceta, BigDecimal precioCarta, Margen margen) {
	}

	/** Platos que usan alguno de unos insumos: cuántos son y los primeros nombres. */
	public record Afectados(int total, List<String> nombres) {
	}

	private static final String BLOQUEO = " order by p.id for update of p";

	private static final String USA_ALGUNO = """
			exists (select 1 from public.plato_items i where i.plato_id = p.id and i.ingrediente_id in (:insumos))""";

	private static final String CON_MARGEN = "(p.precio_carta > 0 and p.costo_base_calculado > 0)";

	/** Solo para ordenar; el que se muestra sale de {@link Margen}. */
	private static final String MARGEN = "(1 - p.costo_base_calculado / p.rendimiento_porciones / nullif(p.precio_carta, 0))";

	private static final String COLUMNAS = """
			p.id, p.nombre, p.categoria, p.activo, p.ruta_foto, p.rendimiento_porciones, p.margen_objetivo_pct,
			p.precio_carta, nullif(p.costo_base_calculado, 0) as costo,
			exists (select 1 from public.plato_items i where i.plato_id = p.id) as con_receta""";

	private static final String FILTRO = """

			where p.negocio_id = :negocio
			and (cast(:categoria as text) is null or p.categoria = :categoria)
			and (cast(:activo as boolean) is null or p.activo = :activo)
			and (cast(:insumo as uuid) is null
			    or exists (select 1 from public.plato_items i where i.plato_id = p.id and i.ingrediente_id = cast(:insumo as uuid)))
			and (not :conMargen or %s)
			and strpos(%s, %s) > 0""".formatted(CON_MARGEN, sinAcentos("p.nombre"), sinAcentos(":buscar"));

	/** Lo más bajo que entra en margen_real_pct. */
	private static final BigDecimal MARGEN_MINIMO = new BigDecimal("-999.99");

	private final JdbcClient jdbc;

	public RepositorioPlatos(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Página de platos por nombre. */
	public List<Tarjeta> listar(UUID negocioId, Filtro filtro, int limite, long desde) {
		return filtrar("select " + COLUMNAS + " from public.platos p" + FILTRO + " order by " + filtro.orden().sql
				+ sinAcentos("p.nombre") + ", p.id limit :limite offset :desde", negocioId, filtro)
			.param("limite", limite)
			.param("desde", desde)
			.query((rs, n) -> tarjeta(rs))
			.list();
	}

	/**
	 * Los activos con menor y con mayor margen: hasta {@code cuantos} de cada punta, sin repetir, de menor a
	 * mayor.
	 */
	public List<Tarjeta> extremos(UUID negocioId, int cuantos) {
		return jdbc.sql("""
				select * from (select %s,
				    row_number() over (order by %s, %s, p.id) as puesto, count(*) over () as total
				  from public.platos p where p.negocio_id = :negocio and p.activo and %s) m
				where puesto <= :cuantos or puesto > total - :cuantos order by puesto"""
			.formatted(COLUMNAS, MARGEN, sinAcentos("p.nombre"), CON_MARGEN))
			.param("negocio", negocioId)
			.param("cuantos", cuantos)
			.query((rs, n) -> tarjeta(rs))
			.list();
	}

	private static Tarjeta tarjeta(ResultSet rs) throws SQLException {
		BigDecimal costo = rs.getBigDecimal("costo");
		BigDecimal porcion = costo == null ? null
				: costo.divide(rs.getBigDecimal("rendimiento_porciones"), MathContext.DECIMAL128);
		BigDecimal precio = rs.getBigDecimal("precio_carta");
		return new Tarjeta(rs.getObject("id", UUID.class), rs.getString("nombre"),
				CategoriaPlato.valueOf(rs.getString("categoria")), rs.getBoolean("activo"), rs.getString("ruta_foto"),
				porcion == null ? null : porcion.setScale(2, RoundingMode.HALF_UP), rs.getBoolean("con_receta"), precio,
				Margen.de(porcion, precio, rs.getBigDecimal("margen_objetivo_pct")));
	}

	public int contar(UUID negocioId, Filtro filtro) {
		return filtrar("select count(*) from public.platos p" + FILTRO, negocioId, filtro).query(Integer.class)
			.single();
	}

	private StatementSpec filtrar(String sql, UUID negocioId, Filtro f) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("categoria", f.categoria() == null ? null : f.categoria().name())
			.param("activo", f.activo())
			.param("insumo", f.insumo())
			.param("conMargen", f.orden() != Orden.NOMBRE)
			.param("buscar", f.buscar());
	}

	/** El plato con su receta y el costo vigente de cada insumo. */
	public Optional<Plato> buscar(UUID negocioId, UUID id) {
		return leer(negocioId, "p.id = :id", Map.of("id", id), "").stream().findFirst();
	}

	/** Los pedidos que son del negocio, sin un orden en particular. */
	public List<Plato> buscar(UUID negocioId, Collection<UUID> ids) {
		return ids.isEmpty() ? List.of() : leer(negocioId, "p.id in (:ids)", Map.of("ids", ids), "");
	}

	/**
	 * Lo trae y bloquea su fila hasta el final de la transacción. Los insumos se bloquean antes que los
	 * platos, siempre en ese orden.
	 */
	public Optional<Plato> bloquear(UUID negocioId, UUID id) {
		return leer(negocioId, "p.id = :id", Map.of("id", id), BLOQUEO).stream().findFirst();
	}

	/** Los pedidos que son del negocio, ya bloqueados, siempre en el mismo orden. */
	public List<Plato> bloquear(UUID negocioId, Collection<UUID> ids) {
		return leer(negocioId, "p.id in (:ids)", Map.of("ids", ids), BLOQUEO);
	}

	/** Los platos que usan alguno de esos insumos, ya bloqueados, siempre en el mismo orden (PC-4). */
	public List<Plato> bloquearLosQueUsan(UUID negocioId, Collection<UUID> insumos) {
		return leer(negocioId, USA_ALGUNO, Map.of("insumos", insumos), BLOQUEO);
	}

	/** Cuántos platos usan alguno de esos insumos y los primeros nombres. */
	public Afectados losQueUsan(UUID negocioId, Collection<UUID> insumos, int nombres) {
		if (insumos.isEmpty()) {
			return new Afectados(0, List.of());
		}
		List<Map.Entry<Integer, String>> filas = jdbc.sql("""
				select p.nombre, count(*) over () as total from public.platos p
				where p.negocio_id = :negocio and %s order by %s, p.id limit :nombres"""
			.formatted(USA_ALGUNO, sinAcentos("p.nombre")))
			.param("negocio", negocioId)
			.param("insumos", insumos)
			.param("nombres", nombres)
			.query((rs, n) -> Map.entry(rs.getInt("total"), rs.getString("nombre")))
			.list();
		return new Afectados(filas.isEmpty() ? 0 : filas.getFirst().getKey(),
				filas.stream().map(Map.Entry::getValue).toList());
	}

	private List<Plato> leer(UUID negocioId, String condicion, Map<String, ?> datos, String bloqueo) {
		List<Plato> sinReceta = jdbc.sql("""
				select p.id, p.nombre, p.categoria, p.activo, p.ruta_foto, p.rendimiento_porciones,
				       p.margen_objetivo_pct, p.precio_carta, p.precio_carta_at
				from public.platos p where p.negocio_id = :negocio and\s""" + condicion + bloqueo)
			.param("negocio", negocioId)
			.params(datos)
			.query((rs, n) -> new Plato(rs.getObject("id", UUID.class), rs.getString("nombre"),
					CategoriaPlato.valueOf(rs.getString("categoria")), rs.getBoolean("activo"),
					rs.getString("ruta_foto"), new Escandallo(rs.getInt("rendimiento_porciones"),
							rs.getBigDecimal("margen_objetivo_pct"), List.of()),
					rs.getBigDecimal("precio_carta"), instante(rs.getObject("precio_carta_at", OffsetDateTime.class))))
			.list();
		// En otra consulta y después de bloquear: así se ve la receta que dejó quien los tenía bloqueados.
		Map<UUID, List<ItemReceta>> recetas = recetas(negocioId, sinReceta.stream().map(Plato::id).toList());
		return sinReceta.stream()
			.map(p -> new Plato(p.id(), p.nombre(), p.categoria(), p.activo(), p.rutaFoto(),
					new Escandallo(p.escandallo().porciones(), p.escandallo().margenObjetivo(),
							recetas.getOrDefault(p.id(), List.of())),
					p.precioCarta(), p.precioDesde()))
			.toList();
	}

	/** Primero los que más pesan en el costo, como en la pantalla 10. */
	private Map<UUID, List<ItemReceta>> recetas(UUID negocioId, List<UUID> platos) {
		if (platos.isEmpty()) {
			return Map.of();
		}
		Map<UUID, List<ItemReceta>> recetas = new HashMap<>();
		jdbc.sql("""
				select i.plato_id, i.cantidad_bruta, i.unidad, i.porcentaje_merma, n.id, n.nombre, n.unidad_medida,
				       nullif(n.costo_unitario_actual, 0) as precio
				from public.plato_items i
				join public.platos p on p.id = i.plato_id
				join public.ingredientes n on n.id = i.ingrediente_id
				where p.negocio_id = :negocio and p.id in (:platos)
				order by i.costo_calculado_item desc, n.nombre, i.id""")
			.param("negocio", negocioId)
			.param("platos", platos)
			.query((RowCallbackHandler) rs -> recetas
				.computeIfAbsent(rs.getObject("plato_id", UUID.class), id -> new ArrayList<>())
				.add(new ItemReceta(insumo(rs), rs.getBigDecimal("cantidad_bruta"),
						Unidad.valueOf(rs.getString("unidad")), rs.getBigDecimal("porcentaje_merma"))));
		return recetas;
	}

	/** Los insumos pedidos que son del negocio, con su costo vigente. */
	public List<InsumoUsado> insumos(UUID negocioId, Collection<UUID> ids) {
		return leerInsumos(negocioId, ids, "");
	}

	/** Igual, pero nadie puede cambiarles el precio ni borrarlos hasta el final de la transacción. */
	public List<InsumoUsado> bloquearInsumos(UUID negocioId, Collection<UUID> ids) {
		return leerInsumos(negocioId, ids, " for share");
	}

	private List<InsumoUsado> leerInsumos(UUID negocioId, Collection<UUID> ids, String bloqueo) {
		if (ids.isEmpty()) {
			return List.of();
		}
		return jdbc.sql("""
				select id, nombre, unidad_medida, nullif(costo_unitario_actual, 0) as precio
				from public.ingredientes where negocio_id = :negocio and id in (:ids) order by id""" + bloqueo)
			.param("negocio", negocioId)
			.param("ids", ids)
			.query((rs, n) -> insumo(rs))
			.list();
	}

	/** Si otro plato del negocio tiene ese nombre, sin distinguir mayúsculas ni acentos. */
	public boolean existeNombre(UUID negocioId, String nombre, UUID excepto) {
		return jdbc.sql("""
				select exists (select 1 from public.platos p
				where p.negocio_id = :negocio and p.id is distinct from cast(:excepto as uuid)
				and %s = %s)""".formatted(sinAcentos("p.nombre"), sinAcentos(":nombre")))
			.param("negocio", negocioId)
			.param("excepto", excepto)
			.param("nombre", nombre)
			.query(Boolean.class)
			.single();
	}

	/** Guarda un plato nuevo; la foto se agrega después. */
	public void insertar(UUID negocioId, Plato p) {
		datos("""
				insert into public.platos (id, negocio_id, nombre, categoria, activo, rendimiento_porciones,
				    costo_base_calculado, margen_objetivo_pct, precio_venta_sugerido)
				values (:id, :negocio, :nombre, :categoria, :activo, :porciones, coalesce(cast(:costo as numeric), 0),
				    :margen, coalesce(cast(:sugerido as numeric), 0))""", negocioId, p);
		guardarReceta(p);
	}

	/** Reemplaza los datos y la receta completa. No toca la foto ni el precio de carta. */
	public void modificar(UUID negocioId, Plato p) {
		datos("""
				update public.platos set nombre = :nombre, categoria = :categoria, activo = :activo,
				    rendimiento_porciones = :porciones, costo_base_calculado = coalesce(cast(:costo as numeric), 0),
				    margen_objetivo_pct = :margen, precio_venta_sugerido = coalesce(cast(:sugerido as numeric), 0)
				where negocio_id = :negocio and id = :id""", negocioId, p);
		jdbc.sql("""
				delete from public.plato_items where plato_id in
				(select id from public.platos where negocio_id = :negocio and id = :id)""")
			.param("negocio", negocioId)
			.param("id", p.id())
			.update();
		guardarReceta(p);
	}

	private void datos(String sql, UUID negocioId, Plato p) {
		Escandallo e = p.escandallo();
		jdbc.sql(sql)
			.param("id", p.id())
			.param("negocio", negocioId)
			.param("nombre", p.nombre())
			.param("categoria", p.categoria().name())
			.param("activo", p.activo())
			.param("porciones", e.porciones())
			.param("costo", e.costo())
			.param("margen", e.margenObjetivo())
			.param("sugerido", e.precioSugerido())
			.update();
	}

	/** Solo después de insertar o modificar el plato, que ya se controló que es del negocio. */
	private void guardarReceta(Plato p) {
		List<ItemReceta> items = p.escandallo().items();
		jdbc.sql("""
				insert into public.plato_items
				    (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma, costo_calculado_item)
				select :plato, d.insumo, d.cantidad, d.unidad, d.merma, coalesce(d.costo, 0)
				from unnest(cast(:insumos as uuid[]), cast(:cantidades as numeric[]), cast(:unidades as text[]),
				    cast(:mermas as numeric[]), cast(:costos as numeric[]))
				    with ordinality as d (insumo, cantidad, unidad, merma, costo, orden)
				order by d.orden""")
			.param("plato", p.id())
			.param("insumos", textos(items, i -> i.insumo().id()))
			.param("cantidades", textos(items, ItemReceta::cantidad))
			.param("unidades", textos(items, i -> i.unidad().name()))
			.param("mermas", textos(items, ItemReceta::merma))
			.param("costos", textos(items, ItemReceta::costo))
			.update();
	}

	/** Cambia el precio de carta y anota cuándo. */
	public void cambiarPrecio(UUID negocioId, UUID id, BigDecimal precio) {
		jdbc.sql("""
				update public.platos set precio_carta = :precio, precio_carta_at = now()
				where negocio_id = :negocio and id = :id""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("precio", precio)
			.update();
	}

	/**
	 * Guarda el costo y el precio sugerido de platos ya bloqueados, y el costo de sus renglones (PC-4). Todos
	 * juntos: la base está lejos del backend y uno por uno tardaría demasiado.
	 */
	public void actualizarCostos(UUID negocioId, List<Plato> platos) {
		if (platos.isEmpty()) {
			return;
		}
		List<Renglon> renglones = platos.stream()
			.flatMap(p -> p.escandallo().items().stream().map(i -> new Renglon(p.id(), i)))
			.toList();
		// Dos renglones con el mismo insumo, cantidad y unidad cuestan lo mismo.
		jdbc.sql("""
				with plato as (
				    update public.platos p set costo_base_calculado = coalesce(d.costo, 0),
				        precio_venta_sugerido = coalesce(d.sugerido, 0)
				    from unnest(cast(:ids as uuid[]), cast(:totales as numeric[]), cast(:sugeridos as numeric[]))
				        as d (id, costo, sugerido)
				    where p.negocio_id = :negocio and p.id = d.id)
				update public.plato_items i set costo_calculado_item = coalesce(d.costo, 0)
				from unnest(cast(:platos as uuid[]), cast(:insumos as uuid[]), cast(:cantidades as numeric[]),
				    cast(:unidades as text[]), cast(:costos as numeric[])) as d (plato, insumo, cantidad, unidad, costo)
				where i.plato_id = d.plato and i.ingrediente_id = d.insumo and i.cantidad_bruta = d.cantidad
				and i.unidad = d.unidad and i.costo_calculado_item <> coalesce(d.costo, 0)""")
			.param("negocio", negocioId)
			.param("ids", textos(platos, Plato::id))
			.param("totales", textos(platos, p -> p.escandallo().costo()))
			.param("sugeridos", textos(platos, p -> p.escandallo().precioSugerido()))
			.param("platos", textos(renglones, Renglon::plato))
			.param("insumos", textos(renglones, r -> r.item().insumo().id()))
			.param("cantidades", textos(renglones, r -> r.item().cantidad()))
			.param("unidades", textos(renglones, r -> r.item().unidad().name()))
			.param("costos", textos(renglones, r -> r.item().costo()))
			.update();
	}

	private record Renglon(UUID plato, ItemReceta item) {
	}

	/** Columna para unnest; null queda null. */
	/**
	 * Agrega al historial el costo por porción, el precio de carta y el margen de los platos en los que el
	 * costo o el precio cambiaron desde el último renglón. Uno sin costo no suma nada.
	 */
	public void registrarHistorial(UUID negocioId, List<Plato> platos) {
		List<Plato> conCosto = platos.stream().filter(p -> p.escandallo().costoPorPorcion() != null).toList();
		if (conCosto.isEmpty()) {
			return;
		}
		jdbc.sql("""
				insert into public.historial_costos_plato
				    (plato_id, costo_porcion, precio_carta, margen_real_pct, fecha_registro)
				select p.id, d.costo, d.precio, d.margen, clock_timestamp()
				from unnest(cast(:ids as uuid[]), cast(:costos as numeric[]), cast(:precios as numeric[]),
				    cast(:margenes as numeric[])) as d (id, costo, precio, margen)
				join public.platos p on p.id = d.id
				where p.negocio_id = :negocio
				and not exists (select 1 from (select h.costo_porcion, h.precio_carta
				      from public.historial_costos_plato h where h.plato_id = p.id
				      order by h.fecha_registro desc, h.id desc limit 1) u
				    where u.costo_porcion = d.costo and u.precio_carta is not distinct from d.precio)""")
			.param("negocio", negocioId)
			.param("ids", textos(conCosto, Plato::id))
			.param("costos", textos(conCosto, p -> p.escandallo().costoPorPorcion()))
			.param("precios", textos(conCosto, Plato::precioCarta))
			.param("margenes",
					textos(conCosto, p -> p.margen() == null ? null : p.margen().real().max(MARGEN_MINIMO)))
			.update();
	}

	/** Cambia la foto; null la quita. */
	public void cambiarFoto(UUID negocioId, UUID id, String ruta) {
		jdbc.sql("update public.platos set ruta_foto = :ruta where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.param("ruta", ruta)
			.update();
	}

	/**
	 * El costo por porción que regía en ese momento; si todavía no tenía, el primero posterior. null sin
	 * historial.
	 */
	public BigDecimal costoEn(UUID negocioId, UUID id, Instant momento) {
		return jdbc.sql("""
				select h.costo_porcion from public.historial_costos_plato h
				join public.platos p on p.id = h.plato_id
				where p.negocio_id = :negocio and p.id = :id
				order by h.fecha_registro > :momento,
				    case when h.fecha_registro <= :momento then h.fecha_registro end desc, h.fecha_registro limit 1""")
			.param("negocio", negocioId)
			.param("id", id)
			.param("momento", momento.atOffset(ZoneOffset.UTC))
			.query(BigDecimal.class)
			.optional()
			.orElse(null);
	}

	public boolean tieneVentas(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select exists (select 1 from public.ventas v join public.platos p on p.id = v.plato_id
				where p.negocio_id = :negocio and p.id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.query(Boolean.class)
			.single();
	}

	/** Borra el plato con su receta y su historial de costos. */
	public void eliminar(UUID negocioId, UUID id) {
		jdbc.sql("""
				delete from public.historial_costos_plato where plato_id in
				(select id from public.platos where negocio_id = :negocio and id = :id)""")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
		jdbc.sql("delete from public.platos where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
	}

	private static Instant instante(OffsetDateTime fecha) {
		return fecha == null ? null : fecha.toInstant();
	}

	private static InsumoUsado insumo(ResultSet rs) throws SQLException {
		return new InsumoUsado(rs.getObject("id", UUID.class), rs.getString("nombre"),
				Unidad.valueOf(rs.getString("unidad_medida")), rs.getBigDecimal("precio"));
	}

}
