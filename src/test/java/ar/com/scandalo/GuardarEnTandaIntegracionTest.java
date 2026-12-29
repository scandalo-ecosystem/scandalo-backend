package ar.com.scandalo;

import static ar.com.scandalo.ConsultasContadas.CONSULTAS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Guardar muchos renglones hace las mismas consultas que guardar dos: la base está lejos del backend (RNF-01). */
@SpringBootTest
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, ConsultasContadas.class })
class GuardarEnTandaIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	private final UUID ana = UUID.randomUUID();

	private UUID resto;

	private UUID proveedor;

	private List<UUID> insumos;

	@BeforeEach
	void preparar() {
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocios.crearConDueno(ana, new NuevoNegocio("Bar", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
		proveedor = jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit) values (:n, 'Mayorista', '30-71234567-1')
				returning id""").param("n", resto).query(UUID.class).single();
		insumos = jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				select :n, 'Insumo ' || k, 'KG', 1000 from generate_series(1, 22) k returning id""")
			.param("n", resto)
			.query(UUID.class)
			.list();
	}

	/** Cuántas consultas hizo un pedido que tiene que salir bien. */
	private int consultas(HttpMethod metodo, String uri, String cuerpo) {
		CONSULTAS.set(0);
		MvcTestResult respuesta = mvc.method(metodo)
			.uri(uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
		assertThat(respuesta.getResponse().getStatus()).as(new String(respuesta.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8))
			.isBetween(200, 299);
		return CONSULTAS.get();
	}

	private static String lista(List<UUID> ids, String formato) {
		return ids.stream().map(formato::formatted).collect(Collectors.joining(", ", "[", "]"));
	}

	private int ajustar(List<UUID> ids) {
		return consultas(HttpMethod.PUT, "/ingredientes/precios", lista(ids, "{\"id\": \"%s\", \"precio\": 1500}"));
	}

	private int confirmar(String numero, List<UUID> ids) {
		return consultas(HttpMethod.POST, "/comprobantes/manuales/confirmar", """
				{"tipo": "FACTURA", "yaEntro": false, "proveedorId": "%s",
				 "numero": "%s", "fecha": "2026-12-01", "total": 5000,
				 "items": %s}""".formatted(proveedor, numero, lista(ids, """
				{"descripcion": "Renglón", "cantidad": 2, "unidad": "KG", "precio": 1300, "subtotal": 2600,
				 "dudoso": false, "excluido": false, "ingredienteId": "%s"}""")));
	}

	private int anular(String numero) {
		return consultas(HttpMethod.POST, "/comprobantes/" + jdbc
			.sql("select id from public.comprobantes where negocio_id = :n and numero_comprobante = :c")
			.param("n", resto)
			.param("c", numero)
			.query(UUID.class)
			.single() + "/anular", "");
	}

	private int crearPlato(String nombre, List<UUID> ids) {
		return consultas(HttpMethod.POST, "/platos", """
				{"nombre": "%s", "categoria": "PRINCIPALES", "porciones": 1, "margenObjetivo": 65, "items": %s}"""
			.formatted(nombre, lista(ids, "{\"ingredienteId\": \"%s\", \"cantidad\": 1, \"unidad\": \"KG\", \"merma\": 0}")));
	}

	@Test
	void ajustarVariosPrecios() {
		assertThat(ajustar(insumos.subList(2, 22))).isEqualTo(ajustar(insumos.subList(0, 2)));
	}

	@Test
	void confirmarYAnularUnaFactura() {
		int dos = confirmar("A-1", insumos.subList(0, 2));
		assertThat(confirmar("A-2", insumos.subList(2, 22))).isEqualTo(dos);

		dos = anular("A-1");
		assertThat(anular("A-2")).isEqualTo(dos);
		assertThat(jdbc.sql("select distinct costo_unitario_actual::int from public.ingredientes where negocio_id = :n")
			.param("n", resto)
			.query(Integer.class)
			.list()).containsExactly(0);
	}

	/** Confirmar se siente en la pantalla: cada consulta de más la demora 0,12 s. */
	@Test
	void confirmarHacePocasConsultas() {
		assertThat(confirmar("B-1", insumos.subList(0, 2))).as("sin platos").isEqualTo(13);

		crearPlato("Milanesa", insumos.subList(2, 4));
		assertThat(confirmar("B-2", insumos.subList(2, 4))).as("con platos").isLessThanOrEqualTo(18);
	}

	@Test
	void anularHacePocasConsultas() {
		confirmar("C-1", insumos.subList(0, 2));
		assertThat(anular("C-1")).as("sin platos").isEqualTo(8);

		crearPlato("Milanesa", insumos.subList(2, 4));
		confirmar("C-2", insumos.subList(2, 4));
		assertThat(anular("C-2")).as("con platos").isLessThanOrEqualTo(11);
	}

	@Test
	void guardarUnaReceta() {
		assertThat(crearPlato("Grande", insumos.subList(2, 22))).isEqualTo(crearPlato("Chico", insumos.subList(0, 2)));
	}

}
