package ar.com.scandalo.pc.repositorio;

import static ar.com.scandalo.comun.repositorio.TextoSql.sinAcentos;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.core.simple.JdbcClient.StatementSpec;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.dominio.Receta;
import ar.com.scandalo.pc.dominio.Receta.Renglon;

/**
 * Los platos activos como los ve la cocina. No lee costos ni precios, tampoco para ordenar (PC-7). Todo
 * método filtra por negocio (RNF-05).
 */
@Repository
public class RepositorioRecetas {

	public record Tarjeta(UUID id, String nombre, CategoriaPlato categoria, String rutaFoto, boolean conReceta) {
	}

	private static final String FILTRO = """

			from public.platos p where p.negocio_id = :negocio and p.activo
			and (cast(:categoria as text) is null or p.categoria = :categoria)
			and strpos(%s, %s) > 0""".formatted(sinAcentos("p.nombre"), sinAcentos(":buscar"));

	private final JdbcClient jdbc;

	public RepositorioRecetas(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Página de platos por nombre. */
	public List<Tarjeta> listar(UUID negocioId, String buscar, CategoriaPlato categoria, int limite, long desde) {
		return filtrar("""
				select p.id, p.nombre, p.categoria, p.ruta_foto,
				       exists (select 1 from public.plato_items i where i.plato_id = p.id) as con_receta""" + FILTRO
				+ " order by " + sinAcentos("p.nombre") + ", p.id limit :limite offset :desde", negocioId, buscar,
				categoria)
			.param("limite", limite)
			.param("desde", desde)
			.query((rs, n) -> new Tarjeta(rs.getObject("id", UUID.class), rs.getString("nombre"),
					CategoriaPlato.valueOf(rs.getString("categoria")), rs.getString("ruta_foto"),
					rs.getBoolean("con_receta")))
			.list();
	}

	public int contar(UUID negocioId, String buscar, CategoriaPlato categoria) {
		return filtrar("select count(*)" + FILTRO, negocioId, buscar, categoria).query(Integer.class).single();
	}

	private StatementSpec filtrar(String sql, UUID negocioId, String buscar, CategoriaPlato categoria) {
		return jdbc.sql(sql)
			.param("negocio", negocioId)
			.param("buscar", buscar)
			.param("categoria", categoria == null ? null : categoria.name());
	}

	public Optional<Receta> buscar(UUID negocioId, UUID id) {
		return jdbc.sql("""
				select p.nombre, p.categoria, p.ruta_foto, p.rendimiento_porciones from public.platos p
				where p.negocio_id = :negocio and p.id = :id and p.activo""")
			.param("negocio", negocioId)
			.param("id", id)
			.query((rs, n) -> new Receta(id, rs.getString("nombre"), CategoriaPlato.valueOf(rs.getString("categoria")),
					rs.getString("ruta_foto"), rs.getInt("rendimiento_porciones"), renglones(negocioId, id)))
			.optional();
	}

	/** Por nombre: el orden por peso, el del escandallo, revelaría qué insumo cuesta más. */
	private List<Renglon> renglones(UUID negocioId, UUID platoId) {
		return jdbc.sql("""
				select n.nombre, i.cantidad_bruta, i.unidad, i.porcentaje_merma
				from public.plato_items i
				join public.platos p on p.id = i.plato_id
				join public.ingredientes n on n.id = i.ingrediente_id
				where p.negocio_id = :negocio and p.id = :id order by %s, i.id""".formatted(sinAcentos("n.nombre")))
			.param("negocio", negocioId)
			.param("id", platoId)
			.query((rs, n) -> new Renglon(rs.getString("nombre"), rs.getBigDecimal("cantidad_bruta"),
					Unidad.valueOf(rs.getString("unidad")), rs.getBigDecimal("porcentaje_merma")))
			.list();
	}

}
