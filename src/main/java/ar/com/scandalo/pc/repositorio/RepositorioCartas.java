package ar.com.scandalo.pc.repositorio;

import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.pc.dominio.Carta;
import ar.com.scandalo.pc.dominio.Carta.Estado;
import ar.com.scandalo.pc.dominio.Carta.Leido;
import ar.com.scandalo.pc.dominio.Carta.Revisado;
import ar.com.scandalo.pc.dominio.CategoriaPlato;

/**
 * Las tareas de lectura de tipo MENU en TAREAS_OCR y los platos que salen de ellas (PC-6). Todo método filtra
 * por negocio (RNF-05).
 */
@Repository
public class RepositorioCartas {

	/** Cómo está cada nombre de una lista, en su orden. */
	public record Nombre(boolean existente, boolean repetido) {
	}

	private static final String EXISTE = """
			exists (select 1 from public.platos p where p.negocio_id = :negocio and %s = %s)"""
		.formatted(sinAcentos("p.nombre"), sinAcentos("d.nombre"));

	private static final String CARTA = """
			select t.id, t.error, t.created_at, t.ruta_archivo,
			       case when t.estado in ('PENDIENTE', 'EN_PROCESO') then 'LEYENDO'
			            when t.estado = 'TERMINADA' and t.error is null then 'POR_REVISAR'
			            else 'CON_ERROR' end as estado
			from public.tareas_ocr t where t.negocio_id = :negocio and t.tipo_documento = 'MENU'\s""";

	private final JdbcClient jdbc;

	public RepositorioCartas(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Frena otra importación del mismo negocio hasta el final de la transacción. */
	public void bloquearNegocio(UUID negocioId) {
		jdbc.sql("select id from public.negocios where id = :negocio for no key update")
			.param("negocio", negocioId)
			.query(UUID.class)
			.single();
	}

	public void insertar(UUID negocioId, UUID usuarioId, UUID id, String ruta) {
		jdbc.sql("""
				insert into public.tareas_ocr (id, negocio_id, usuario_id, tipo_documento, ruta_archivo)
				values (:id, :negocio, :usuario, 'MENU', :ruta)""")
			.param("id", id)
			.param("negocio", negocioId)
			.param("usuario", usuarioId)
			.param("ruta", ruta)
			.update();
	}

	/** La carta en curso, sin sus platos. */
	public Optional<Carta> actual(UUID negocioId) {
		return jdbc.sql(CARTA + "order by t.created_at desc limit 1")
			.param("negocio", negocioId)
			.query(RepositorioCartas::carta)
			.optional();
	}

	/** La reserva hasta el final de la transacción, para que no se confirme dos veces. */
	public Optional<Carta> bloquear(UUID negocioId, UUID id) {
		return jdbc.sql(CARTA + "and t.id = :id for update")
			.param("negocio", negocioId)
			.param("id", id)
			.query(RepositorioCartas::carta)
			.optional();
	}

	/** Los platos leídos, en el orden de la carta. */
	public List<Leido> platos(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select d.nombre, d.categoria, d.precio, d.dudoso, %s as existente
				from public.tareas_ocr t,
				    rows from (jsonb_to_recordset(t.resultado -> 'platos')
				        as (nombre text, categoria text, precio numeric, dudoso boolean)) with ordinality
				        as d (nombre, categoria, precio, dudoso, orden)
				where t.negocio_id = :negocio and t.id = :id order by d.orden""".formatted(EXISTE))
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, n) -> new Leido(rs.getString("nombre"), CategoriaPlato.valueOf(rs.getString("categoria")),
					rs.getBigDecimal("precio"), rs.getBoolean("dudoso"), rs.getBoolean("existente")))
			.list();
	}

	public void borrar(UUID negocioId, UUID id) {
		jdbc.sql("delete from public.tareas_ocr where negocio_id = :negocio and id = :id")
			.param("negocio", negocioId)
			.param("id", id)
			.update();
	}

	/** Sin distinguir mayúsculas ni acentos, como al crear un plato. */
	public List<Nombre> controlarNombres(UUID negocioId, List<String> nombres) {
		return jdbc.sql("""
				select %s as existente, count(*) over (partition by %s) > 1 as repetido
				from unnest(cast(:nombres as text[])) with ordinality as d (nombre, orden) order by d.orden"""
			.formatted(EXISTE, sinAcentos("d.nombre")))
			.param("negocio", negocioId)
			.param("nombres", nombres.toArray(String[]::new))
			.query((rs, n) -> new Nombre(rs.getBoolean("existente"), rs.getBoolean("repetido")))
			.list();
	}

	/** Todos juntos, activos y sin receta: la base está lejos y de a uno tardaría demasiado. */
	public void crearPlatos(UUID negocioId, List<Revisado> platos, BigDecimal margen) {
		jdbc.sql("""
				insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct,
				    precio_carta, precio_carta_at)
				select :negocio, d.nombre, d.categoria, 1, :margen, d.precio, case when d.precio is not null then now() end
				from unnest(cast(:nombres as text[]), cast(:categorias as text[]), cast(:precios as numeric[]))
				    as d (nombre, categoria, precio)""")
			.param("negocio", negocioId)
			.param("margen", margen)
			.param("nombres", columna(platos, Revisado::nombre))
			.param("categorias", columna(platos, p -> p.categoria().name()))
			.param("precios", columna(platos, p -> p.precio() == null ? null : p.precio().toPlainString()))
			.update();
	}

	private static String[] columna(List<Revisado> platos, Function<Revisado, String> dato) {
		return platos.stream().map(dato).toArray(String[]::new);
	}

	private static Carta carta(ResultSet rs, int n) throws SQLException {
		return new Carta(rs.getObject("id", UUID.class), Estado.valueOf(rs.getString("estado")), rs.getString("error"),
				rs.getObject("created_at", OffsetDateTime.class).toInstant(), rs.getString("ruta_archivo"), List.of());
	}

}
