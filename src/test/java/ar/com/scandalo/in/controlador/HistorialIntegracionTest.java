package ar.com.scandalo.in.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Historial, variación de 30 días y resumen de punta a punta, con PostgreSQL (CU-18, IN-3). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class HistorialIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	private UUID ana;

	private UUID resto;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
	}

	private UUID insumo(String nombre) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, categoria)
				values (:n, :nombre, 'KG', 'DESPENSA') returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.query(UUID.class)
			.single();
	}

	/** Precio cargado hace esa cantidad de días. */
	private void precio(UUID insumo, int haceDias, String precio) {
		jdbc.sql("""
				with h as (insert into public.historial_precios (ingrediente_id, precio_unitario, origen, fecha_registro)
				values (:i, cast(:p as numeric), 'AJUSTE_MANUAL', now() - make_interval(days => :d)))
				update public.ingredientes set costo_unitario_actual = cast(:p as numeric) where id = :i""")
			.param("i", insumo)
			.param("p", precio)
			.param("d", haceDias)
			.update();
	}

	private UUID conPrecios(String nombre, Object... diasYPrecios) {
		UUID id = insumo(nombre);
		for (int i = 0; i < diasYPrecios.length; i += 2) {
			precio(id, (int) diasYPrecios[i], (String) diasYPrecios[i + 1]);
		}
		return id;
	}

	private MvcTestResult ver(String uri) {
		return mvc.get()
			.uri("/ingredientes" + uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	private void esperar(String uri, String json) {
		assertThat(ver(uri)).hasStatusOk().bodyJson().isLenientlyEqualTo(json);
	}

	@Test
	void in3TablaConVariacionDelMasNuevoAlMasViejo() {
		UUID harina = conPrecios("Harina", 10, "980", 2, "1050");

		esperar("/" + harina + "/historial", """
				{"nombre": "Harina", "categoria": "DESPENSA", "unidad": "KG", "precio": 1050.00, "total": 2,
				 "renglones": [{"precio": 1050.00, "variacion": 7.1, "origen": "AJUSTE_MANUAL", "proveedor": null},
				               {"precio": 980.00, "variacion": null}],
				 "puntos": [{"precio": 980.00}, {"precio": 1050.00}]}""");
	}

	@Test
	void in3ProveedorDeLaFacturaYAnuladosAfuera() {
		UUID queso = conPrecios("Queso", 20, "1000");
		jdbc.sql("""
				with p as (insert into public.proveedores (negocio_id, razon_social, cuit)
				    values (:n, 'Mayorista Central', '30-71234567-1') returning id),
				c as (insert into public.comprobantes (negocio_id, proveedor_id, tipo, origen)
				    select :n, id, 'FACTURA', 'MANUAL' from p returning id)
				insert into public.historial_precios
				    (ingrediente_id, comprobante_id, precio_unitario, origen, fecha_registro, anulado)
				select :i, c.id, v.precio, 'FACTURA', now() - make_interval(days => v.dias), v.anulado
				from c, (values (9999, 5, true), (1100, 3, false)) v (precio, dias, anulado)""")
			.param("n", resto)
			.param("i", queso)
			.update();

		esperar("/" + queso + "/historial", """
				{"total": 2, "renglones": [{"precio": 1100.00, "variacion": 10.0, "proveedor": "Mayorista Central"},
				 {"precio": 1000.00}], "puntos": [{"precio": 1000.00}, {"precio": 1100.00}]}""");
		esperar("", "{\"insumos\": [{\"variacion\": 10.0, \"evolucion\": [1000.00, 1100.00]}]}");
	}

	@Test
	void in3PaginaElHistorialSinPerderElPrecioAnterior() {
		UUID sal = insumo("Sal");
		for (int d = 21; d >= 1; d--) {
			precio(sal, d, String.valueOf(1000 - d * 10));
		}
		esperar("/" + sal + "/historial?pagina=2", """
				{"total": 21, "renglones": [{"precio": 790.00, "variacion": null}]}""");
		assertThat(ver("/" + sal + "/historial")).bodyJson()
			.extractingPath("$.renglones[19].variacion")
			.isEqualTo(1.3);
		// La lista recorta los puntos, pero compara con el primero.
		assertThat(ver("")).bodyJson().extractingPath("$.insumos[0].evolucion").asArray().hasSize(12)
			.startsWith(790.0, 890.0);
		assertThat(ver("/" + sal + "/historial?pagina=0")).hasStatus(400);
	}

	@Test
	void in3SinPrecios() {
		esperar("/" + insumo("Perejil") + "/historial", """
				{"precio": null, "total": 0, "renglones": [], "puntos": []}""");
	}

	@Test
	void in3VariacionDe30Dias() {
		conPrecios("A sube", 40, "1000", 20, "1100", 0, "1200");
		conPrecios("B baja", 29, "2000", 1, "1938");
		conPrecios("C nuevo", 5, "500");
		conPrecios("D viejo", 60, "300", 31, "400");
		conPrecios("E sin precio");
		conPrecios("F vuelve", 45, "100", 10, "150", 5, "100");
		conPrecios("G sube más", 35, "100", 3, "150");

		esperar("", """
				{"insumos": [{"variacion": 20.0, "evolucion": [1000.00, 1100.00, 1200.00]}, {"variacion": -3.1},
				 {"variacion": 0.0, "evolucion": [500.00]}, {"variacion": null, "evolucion": []},
				 {"variacion": null}, {"variacion": 0.0}, {"variacion": 50.0}]}""");
		esperar("/resumen", """
				{"variaciones": {"aumentaron": {"cantidad": 2, "porcentaje": 29},
				  "disminuyeron": {"cantidad": 1, "porcentaje": 14}, "sinCambios": {"cantidad": 2, "porcentaje": 29},
				  "sinActualizar": {"cantidad": 2, "porcentaje": 28}, "total": 7},
				 "mayores": [{"nombre": "G sube más", "variacion": 50.0}, {"nombre": "A sube", "variacion": 20.0}]}""");
		esperar("?orden=aumento", """
				{"total": 2, "insumos": [{"nombre": "G sube más"}, {"nombre": "A sube"}]}""");
		esperar("?orden=aumento&tamano=1&pagina=2", "{\"total\": 2, \"insumos\": [{\"nombre\": \"A sube\"}]}");
		esperar("?orden=aumento&buscar=mas", "{\"total\": 1, \"insumos\": [{\"nombre\": \"G sube más\"}]}");
		esperar("?orden=aumento&categoria=CARNES", "{\"total\": 0, \"insumos\": []}");
	}

	@Test
	void in3SoloLosCincoMayores() {
		for (int i = 1; i <= 6; i++) {
			conPrecios("Insumo " + i, 5, "100", 1, String.valueOf(100 + i));
		}
		assertThat(ver("/resumen")).bodyJson().extractingPath("$.mayores[*].nombre").asArray()
			.containsExactly("Insumo 6", "Insumo 5", "Insumo 4", "Insumo 3", "Insumo 2");
	}

	@Test
	void in3ElCocineroNoVeElHistorialNiQueAumento() {
		UUID sal = conPrecios("Sal", 5, "100", 1, "200");
		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n")
			.param("n", resto)
			.update();

		assertThat(ver("/" + sal + "/historial")).hasStatus(403);
		assertThat(ver("/resumen")).hasStatus(403);
		assertThat(ver("?orden=aumento")).hasStatus(403);
		assertThat(ver("")).bodyJson().extractingPath("$.insumos[0]").asMap().doesNotContainKeys("variacion",
				"evolucion");
	}

	@Test
	void cp12HistorialDeOtroNegocioEs404() {
		UUID sal = conPrecios("Sal", 5, "100", 1, "200");
		resto = negocio();

		assertThat(ver("/" + sal + "/historial")).hasStatus(404);
		esperar("/resumen", "{\"variaciones\": {\"total\": 0}, \"mayores\": []}");
	}

}
