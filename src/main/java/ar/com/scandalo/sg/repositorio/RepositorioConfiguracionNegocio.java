package ar.com.scandalo.sg.repositorio;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;

/** Datos, plan y eliminación de un negocio (SG-2, SG-7, SG-8). Los métodos se llaman dentro de una transacción. */
@Repository
public class RepositorioConfiguracionNegocio {

	/** Archivos del negocio en cada bucket. */
	public record Archivos(List<String> comprobantes, List<String> fotos) {
	}

	private static final String DE_SUS_INGREDIENTES = " where ingrediente_id in (select id from public.ingredientes where negocio_id = :n)";

	/** De las que dependen de otras hacia NEGOCIOS. Los renglones se borran solos con su comprobante, plato o pedido. */
	private static final List<String> BORRADO = List.of("public.alertas where negocio_id = :n",
			"public.invitaciones where negocio_id = :n", "public.movimientos_stock where negocio_id = :n",
			"public.ventas where negocio_id = :n", "public.historial_precios" + DE_SUS_INGREDIENTES,
			"public.comprobantes where negocio_id = :n", "public.pedidos_proveedor where negocio_id = :n",
			"public.tareas_ocr where negocio_id = :n",
			"public.historial_costos_plato where plato_id in (select id from public.platos where negocio_id = :n)",
			"public.platos where negocio_id = :n", "public.proveedores_ingredientes" + DE_SUS_INGREDIENTES,
			"public.proveedores where negocio_id = :n", "public.ingredientes where negocio_id = :n",
			"public.usuario_negocios where negocio_id = :n", "public.negocios where id = :n");

	private final JdbcClient jdbc;

	public RepositorioConfiguracionNegocio(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Todo menos el plan. */
	public void modificar(UUID negocio, NuevoNegocio d) {
		jdbc.sql("""
				update public.negocios
				set nombre = :nombre, tipo_rubro = :rubro, cuit_rut = :cuit, moneda_defecto = :moneda
				where id = :n""")
			.param("nombre", d.nombre())
			.param("rubro", d.rubro().name())
			.param("cuit", d.cuit())
			.param("moneda", d.moneda().name())
			.param("n", negocio)
			.update();
	}

	public void cambiarPlan(UUID negocio, Plan plan) {
		jdbc.sql("update public.negocios set plan = :plan where id = :n")
			.param("plan", plan.name())
			.param("n", negocio)
			.update();
	}

	/**
	 * Frena todo lo que quiera agregar algo al negocio. Primero espera las lecturas en curso: el lector toma su
	 * tarea y después el negocio, y en el orden inverso se trabarían entre sí.
	 */
	public void bloquearTodo(UUID negocio) {
		jdbc.sql("select id from public.tareas_ocr where negocio_id = :n order by id for update")
			.param("n", negocio)
			.query(UUID.class)
			.list();
		jdbc.sql("select id from public.negocios where id = :n for update").param("n", negocio).query(UUID.class).list();
	}

	public Archivos archivos(UUID negocio) {
		return new Archivos(rutas("""
				select ruta_archivo from public.comprobantes where negocio_id = :n and ruta_archivo is not null
				union select ruta_archivo from public.tareas_ocr where negocio_id = :n""", negocio),
				rutas("select ruta_foto from public.platos where negocio_id = :n and ruta_foto is not null", negocio));
	}

	public void eliminar(UUID negocio) {
		BORRADO.forEach(tabla -> jdbc.sql("delete from " + tabla).param("n", negocio).update());
	}

	private List<String> rutas(String sql, UUID negocio) {
		return jdbc.sql(sql).param("n", negocio).query(String.class).list();
	}

}
