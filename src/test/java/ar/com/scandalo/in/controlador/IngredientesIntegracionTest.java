package ar.com.scandalo.in.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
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

/** Insumos de punta a punta, con PostgreSQL (CU-17, IN-1, IN-2). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class IngredientesIntegracionTest {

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
		ana = usuario();
		resto = negocio(Plan.AVANZADO);
	}

	private UUID usuario() {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, id + "@ejemplo.com", "Ana", Instant.now());
		return id;
	}

	private UUID negocio(Plan plan) {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato Resto", Rubro.BAR, null, Moneda.ARS, plan));
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	private MvcTestResult pedir(HttpMethod metodo, UUID negocio, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri(uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, negocio.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult crear(String cuerpo) {
		return pedir(HttpMethod.POST, resto, "/ingredientes", cuerpo);
	}

	private MvcTestResult editar(UUID id, String cuerpo) {
		return pedir(HttpMethod.PUT, resto, "/ingredientes/" + id, cuerpo);
	}

	private MvcTestResult borrar(UUID id) {
		return pedir(HttpMethod.DELETE, resto, "/ingredientes/" + id, "");
	}

	private MvcTestResult precios(String cuerpo) {
		return pedir(HttpMethod.PUT, resto, "/ingredientes/precios", cuerpo);
	}

	private MvcTestResult ver(String consulta) {
		return pedir(HttpMethod.GET, resto, "/ingredientes" + consulta, "");
	}

	/** Crea el insumo y devuelve su id; precio null = sin precio. */
	private UUID insumo(String nombre, String categoria, String precio) {
		assertThat(crear("""
				{"nombre": "%s", "categoria": "%s", "unidad": "KG", "precio": %s}"""
			.formatted(nombre, categoria, precio))).hasStatus(201);
		return jdbc.sql("select id from public.ingredientes where negocio_id = :n and nombre = :nombre")
			.param("n", resto)
			.param("nombre", nombre)
			.query(UUID.class)
			.single();
	}

	/** «precio origen usuario» de cada renglón, del más viejo al más nuevo. */
	private List<String> historial(UUID id) {
		return jdbc.sql("""
				select precio_unitario || ' ' || origen || ' ' || usuario_id from public.historial_precios
				where ingrediente_id = :id order by fecha_registro""").param("id", id).query(String.class).list();
	}

	private String ajuste(String precio) {
		return precio + " AJUSTE_MANUAL " + ana;
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	@Test
	void in1AltaConPrecioQuedaEnLaListaYEnElHistorial() {
		UUID id = insumo("Queso mozzarella", "LACTEOS", "\"6330\"");

		assertThat(ver("")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"total": 1, "insumos": [{"nombre": "Queso mozzarella", "categoria": "LACTEOS", "unidad": "KG",
				 "precio": 6330.00, "unidadFija": true}]}""");
		assertThat(ver("")).bodyJson().extractingPath("$.insumos[0].actualizado").isNotNull();
		assertThat(historial(id)).containsExactly(ajuste("6330.00"));
	}

	@Test
	void in1AltaSinCategoriaNiPrecio() {
		assertThat(crear("{\"nombre\": \"  Perejil   fresco \", \"unidad\": \"UNIDAD\"}")).hasStatus(201);

		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"nombre": "Perejil fresco", "categoria": "OTROS", "precio": null, "actualizado": null,
				 "unidadFija": false}]}""");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			{"nombre": " ", "unidad": "KG"}                       | Escribí el nombre del insumo.
			{"nombre": "Sal"}                                     | Elegí la unidad.
			{"nombre": "Sal", "unidad": "KG", "precio": 0}        | El precio tiene que ser mayor que cero.
			{"nombre": "Sal", "unidad": "KG", "precio": -5}       | El precio tiene que ser mayor que cero.
			{"nombre": "Sal", "unidad": "KG", "precio": 0.001}    | El precio tiene que ser mayor que cero.
			{"nombre": "Sal", "unidad": "KG", "precio": 1e15}     | Revisá los datos ingresados.
			{"nombre": "Sal", "unidad": "KG", "precio": "abc"}    | Revisá los datos ingresados.
			{"nombre": "Sal", "unidad": "LIBRA"}                  | Revisá los datos ingresados.
			{"nombre": "Sal", "unidad": "KG", "categoria": "Una categoría con un nombre larguísimo, de más de 40"} | El nombre de la categoría puede tener hasta 40 caracteres.
			{"nombre": "Sal", "unidad": "KG", "stockMinimo": -1}  | Revisá los datos ingresados.
			{"nombre": "Sal", "unidad": "KG", "stockMinimo": 5, "stockDeseado": 3} | El stock deseado no puede ser menor que el mínimo.
			""")
	void in1RechazaDatosInvalidos(String cuerpo, String mensaje) {
		esError(crear(cuerpo), 400, mensaje);
		assertThat(ver("")).bodyJson().extractingPath("$.total").isEqualTo(0);
	}

	@Test
	void in1RechazaUnNombreDeMasDe120() {
		esError(crear("{\"nombre\": \"" + "a".repeat(121) + "\", \"unidad\": \"KG\"}"), 400,
				"El nombre puede tener hasta 120 caracteres.");
	}

	@Test
	void in1NombreRepetidoSinMayusculasNiAcentos() {
		UUID limon = insumo("Limón", "VERDURAS", "null");
		UUID naranja = insumo("Naranja", "VERDURAS", "null");
		String repetido = "Ya tenés un insumo con ese nombre.";

		esError(crear("{\"nombre\": \"limon\", \"unidad\": \"KG\"}"), 409, repetido);
		esError(editar(naranja, "{\"nombre\": \"LIMÓN\", \"unidad\": \"KG\"}"), 409, repetido);
		assertThat(editar(limon, "{\"nombre\": \"limón\", \"unidad\": \"KG\"}")).hasStatus(204);
		assertThat(pedir(HttpMethod.POST, negocio(Plan.BASICO), "/ingredientes",
				"{\"nombre\": \"Limón\", \"unidad\": \"KG\"}"))
			.hasStatus(201);
	}

	@Test
	void in1LaUnidadQuedaFijaConPreciosOEnUnaReceta() {
		UUID libre = insumo("Sal", "DESPENSA", "null");
		UUID conPrecio = insumo("Harina", "DESPENSA", "980");
		UUID enReceta = insumo("Orégano", "DESPENSA", "null");
		plato("Pizza", enReceta);
		String fija = "No se puede cambiar la unidad porque el insumo ya tiene precios o está en una receta o en un pedido.";

		assertThat(editar(libre, "{\"nombre\": \"Sal\", \"unidad\": \"G\"}")).hasStatus(204);
		esError(editar(conPrecio, "{\"nombre\": \"Harina\", \"unidad\": \"UNIDAD\", \"precio\": 980}"), 409, fija);
		esError(editar(enReceta, "{\"nombre\": \"Orégano\", \"unidad\": \"L\"}"), 409, fija);
	}

	private void plato(String nombre, UUID ingrediente) {
		jdbc.sql("""
				with p as (insert into public.platos (negocio_id, nombre, rendimiento_porciones, margen_objetivo_pct)
				values (:n, :nombre, 1, 65) returning id)
				insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad)
				select id, :i, 1, 'KG' from p""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("i", ingrediente)
			.update();
	}

	@Test
	void in1NoEliminaUnInsumoDeUnaRecetaYDiceEnQuePlatosEsta() {
		UUID queso = insumo("Queso", "LACTEOS", "6330");
		plato("Pizza mozzarella", queso);
		plato("Milanesa napolitana", queso);

		esError(borrar(queso), 409,
				"No se puede eliminar porque está en estos platos: Milanesa napolitana, Pizza mozzarella.");
	}

	@Test
	void in1NoEliminaUnInsumoConCompras() {
		UUID queso = insumo("Queso", "LACTEOS", "6330");
		jdbc.sql("""
				with c as (insert into public.comprobantes (negocio_id, tipo, estado, origen)
				values (:n, 'FACTURA', 'POR_REVISAR', 'MANUAL') returning id)
				insert into public.comprobante_items (comprobante_id, ingrediente_id, descripcion)
				select id, :i, 'Queso' from c""").param("n", resto).param("i", queso).update();

		esError(borrar(queso), 409, "No se puede eliminar porque tiene compras registradas.");
	}

	@Test
	void in1EliminaUnInsumoSinUsoConSusAjustes() {
		UUID sal = insumo("Sal", "DESPENSA", "500");

		assertThat(borrar(sal)).hasStatus(204);
		assertThat(ver("")).bodyJson().extractingPath("$.total").isEqualTo(0);
		assertThat(historial(sal)).isEmpty();
	}

	@Test
	void in1BuscaFiltraYPagina() {
		insumo("Limón", "VERDURAS", "null");
		insumo("Licor de limón", "BEBIDAS", "null");
		insumo("Ajo", "VERDURAS", "null");
		insumo("100% cacao", "DESPENSA", "null");

		assertThat(ver("?buscar=LIMON&categoria=VERDURAS")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "insumos": [{"nombre": "Limón"}]}""");
		assertThat(ver("?tamano=2&pagina=2")).bodyJson().isLenientlyEqualTo("""
				{"total": 4, "insumos": [{"nombre": "Licor de limón"}, {"nombre": "Limón"}]}""");
		assertThat(ver("?buscar=%")).bodyJson().extractingPath("$.total").isEqualTo(1);
		assertThat(ver("?buscar=pescado")).bodyJson().extractingPath("$.total").isEqualTo(0);
		assertThat(ver("?tamano=201")).hasStatus(400);
		assertThat(ver("?pagina=0")).hasStatus(400);
		assertThat(ver("?categoria=X")).bodyJson().extractingPath("$.total").isEqualTo(0);
		assertThat(ver("?orden=X")).hasStatus(400);
	}

	@Test
	void in1CategoriasPropiasDelNegocio() {
		insumo("Palta", "  Frutos   secos ", "null");
		insumo("Nuez", "FRUTOS SECOS", "null");
		insumo("Servilletas", "Descartables", "null");
		insumo("Pimentón", "especias y CONDIMENTOS", "null");
		insumo("Tomate", "Verduras", "null");
		insumo("Arroz", "Almacen", "null");

		assertThat(ver("/categorias")).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				["Descartables", "Frutos secos"]""");
		assertThat(ver("?categoria=Frutos secos")).bodyJson().isLenientlyEqualTo("""
				{"total": 2, "insumos": [{"nombre": "Nuez", "categoria": "Frutos secos"}, {"nombre": "Palta"}]}""");
		assertThat(ver("?categoria=ESPECIAS")).bodyJson().extractingPath("$.total").isEqualTo(1);
		assertThat(ver("?categoria=VERDURAS")).bodyJson().extractingPath("$.total").isEqualTo(1);
		assertThat(ver("?categoria=DESPENSA")).bodyJson().extractingPath("$.total").isEqualTo(1);

		// Sin insumos que la usen, deja de ofrecerse.
		assertThat(borrar(jdbc.sql("select id from public.ingredientes where negocio_id = :n and nombre = 'Servilletas'")
			.param("n", resto)
			.query(UUID.class)
			.single())).hasStatus(204);
		rol("COCINERO");
		assertThat(ver("/categorias")).bodyJson().isStrictlyEqualTo("[\"Frutos secos\"]");

		// Otro negocio no las ve (CP-12).
		UUID otro = negocios.crearConDueno(ana, new NuevoNegocio("Otro", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
		assertThat(pedir(HttpMethod.GET, otro, "/ingredientes/categorias", "")).bodyJson().isStrictlyEqualTo("[]");
	}

	@Test
	void in1ElCocineroConsultaSinCostosYNoCambiaNada() {
		UUID sal = insumo("Sal", "DESPENSA", "500");
		rol("COCINERO");

		assertThat(ver("")).hasStatusOk().bodyJson().extractingPath("$.insumos[0]").asMap()
			.containsOnlyKeys("id", "nombre", "categoria", "unidad", "stock");
		assertThat(crear("{\"nombre\": \"Ajo\", \"unidad\": \"KG\"}")).hasStatus(403);
		assertThat(editar(sal, "{\"nombre\": \"Ajo\", \"unidad\": \"KG\", \"precio\": 1}")).hasStatus(403);
		assertThat(borrar(sal)).hasStatus(403);
		assertThat(precios("[{\"id\": \"" + sal + "\", \"precio\": 1}]")).hasStatus(403);
		assertThat(historial(sal)).hasSize(1);
	}

	@Test
	void in1ElEncargadoPuedeGestionar() {
		rol("ENCARGADO");
		UUID sal = insumo("Sal", "DESPENSA", "500");
		assertThat(borrar(sal)).hasStatus(204);
	}

	@Test
	void in1StockSoloEnElPlanAvanzado() {
		UUID sal = insumo("Sal", "DESPENSA", "null");
		assertThat(editar(sal,
				"{\"nombre\": \"Sal\", \"unidad\": \"KG\", \"stockMinimo\": \"2.5\", \"stockDeseado\": 10.0}"))
			.hasStatus(204);
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"stockMinimo": 2.5, "stockDeseado": 10.0}]}""");

		plan("BASICO");
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"stockMinimo": null, "stockDeseado": null}]}""");
		esError(editar(sal, "{\"nombre\": \"Sal\", \"unidad\": \"KG\", \"stockMinimo\": 1}"), 403,
				NegocioActivo.PLAN_AVANZADO);
		assertThat(editar(sal, "{\"nombre\": \"Sal fina\", \"unidad\": \"KG\"}")).hasStatus(204);

		plan("AVANZADO");
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"nombre": "Sal fina", "stockMinimo": 2.5, "stockDeseado": 10.0}]}""");
	}

	private void plan(String plan) {
		jdbc.sql("update public.negocios set plan = :p where id = :n").param("p", plan).param("n", resto).update();
	}

	@Test
	void in2AjustaVariosPreciosJuntos() {
		UUID harina = insumo("Harina", "DESPENSA", "980");
		UUID arroz = insumo("Arroz", "DESPENSA", "1320");
		UUID sal = insumo("Sal", "DESPENSA", "500");

		assertThat(precios("""
				[{"id": "%s", "precio": "1050"}, {"id": "%s", "precio": "1400.50"}, {"id": "%s", "precio": "500"}]"""
			.formatted(harina, arroz, sal))).hasStatus(204);

		assertThat(historial(harina)).containsExactly(ajuste("980.00"), ajuste("1050.00"));
		assertThat(historial(arroz)).containsExactly(ajuste("1320.00"), ajuste("1400.50"));
		assertThat(historial(sal)).containsExactly(ajuste("500.00"));
		assertThat(ver("?buscar=arroz")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"precio": 1400.50}]}""");
	}

	@Test
	void in2UnPrecioInvalidoNoCambiaNinguno() {
		UUID harina = insumo("Harina", "DESPENSA", "980");
		UUID arroz = insumo("Arroz", "DESPENSA", "1320");

		esError(precios("[{\"id\": \"%s\", \"precio\": 1050}, {\"id\": \"%s\", \"precio\": 0}]".formatted(harina,
				arroz)), 400, "El precio tiene que ser mayor que cero.");
		assertThat(precios("[{\"precio\": 5}]")).hasStatus(400);
		assertThat(historial(harina)).hasSize(1);
	}

	@Test
	void in2EditarCambiaElPrecioPeroNoLoBorra() {
		UUID harina = insumo("Harina", "DESPENSA", "980");

		assertThat(editar(harina, "{\"nombre\": \"Harina 000\", \"unidad\": \"KG\", \"precio\": 980}")).hasStatus(204);
		assertThat(historial(harina)).hasSize(1);
		assertThat(editar(harina, "{\"nombre\": \"Harina 000\", \"unidad\": \"KG\", \"precio\": 990}")).hasStatus(204);
		assertThat(historial(harina)).containsExactly(ajuste("980.00"), ajuste("990.00"));
		esError(editar(harina, "{\"nombre\": \"Harina 000\", \"unidad\": \"KG\"}"), 400,
				"El precio tiene que ser mayor que cero.");
	}

	@Test
	void cp12InsumoDeOtroNegocioEs404() {
		UUID sal = insumo("Sal", "DESPENSA", "500");
		UUID propio = insumo("Ajo", "VERDURAS", "300");
		UUID otro = resto;
		resto = negocio(Plan.AVANZADO);

		assertThat(ver("")).bodyJson().extractingPath("$.total").isEqualTo(0);
		assertThat(editar(sal, "{\"nombre\": \"Sal\", \"unidad\": \"KG\", \"precio\": 1}")).hasStatus(404);
		assertThat(borrar(sal)).hasStatus(404);
		resto = otro;
		UUID ajeno = UUID.randomUUID();
		assertThat(precios("[{\"id\": \"%s\", \"precio\": 9}, {\"id\": \"%s\", \"precio\": 9}]".formatted(propio,
				ajeno))).hasStatus(404);
		assertThat(historial(propio)).hasSize(1);
		assertThat(historial(sal)).hasSize(1);
	}

	@Test
	void in2ElHistorialSigueElOrdenDeLosCambios() {
		UUID harina = insumo("Harina", "DESPENSA", "5");
		String cambios = IntStream.rangeClosed(1, 6)
			.mapToObj(n -> "{\"id\": \"%s\", \"precio\": %d0}".formatted(harina, n))
			.collect(Collectors.joining(",", "[", "]"));

		assertThat(precios(cambios)).hasStatus(204);

		assertThat(jdbc.sql("""
				select cast(precio_unitario as int) from public.historial_precios
				where ingrediente_id = :id order by fecha_registro, id""")
			.param("id", harina)
			.query(Integer.class)
			.list()).containsExactly(5, 10, 20, 30, 40, 50, 60);
		// Una sola alerta, del primer precio al último (AN-1).
		assertThat(jdbc.sql("select mensaje from public.alertas where entidad_id = :id")
			.param("id", harina)
			.query(String.class)
			.list()).singleElement()
			.asString()
			.contains("Pasó de $ 5 a $ 60 por ");
	}

}
