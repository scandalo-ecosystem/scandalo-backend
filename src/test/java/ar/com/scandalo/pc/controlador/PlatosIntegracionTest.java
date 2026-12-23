package ar.com.scandalo.pc.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import com.jayway.jsonpath.JsonPath;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.NoDisponible;
import ar.com.scandalo.comun.archivos.TipoArchivo;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes;
import ar.com.scandalo.in.repositorio.RepositorioIngredientes.DatosGuardados;
import ar.com.scandalo.in.dominio.Categoria;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Platos de punta a punta, con PostgreSQL y Storage simulado (CU-21, CU-23, PC-1, PC-2, PC-3, PC-5, PC-7, CP-07, CP-08, CP-11, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PlatosIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private RepositorioIngredientes ingredientes;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private AlmacenArchivos almacen;

	private UUID ana;

	private UUID resto;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
		when(almacen.enlaces(eq(Bucket.PLATOS), anyCollection())).thenAnswer(i -> {
			Collection<String> rutas = i.getArgument(1);
			return rutas.stream().collect(Collectors.toMap(Function.identity(), r -> "https://fotos/" + r));
		});
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	private UUID insumo(UUID negocio, String nombre, Unidad unidad, String precio) {
		UUID id = ingredientes.insertar(negocio, new DatosGuardados(nombre, Categoria.OTROS, unidad, null, null));
		precio(id, precio);
		return id;
	}

	private UUID insumo(String nombre, Unidad unidad, String precio) {
		return insumo(resto, nombre, unidad, precio);
	}

	private void precio(UUID insumo, String precio) {
		jdbc.sql("update public.ingredientes set costo_unitario_actual = cast(:p as numeric) where id = :id")
			.param("p", precio)
			.param("id", insumo)
			.update();
	}

	private MvcTestResult pedir(HttpMethod metodo, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri("/platos" + uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult ver(String uri) {
		return pedir(HttpMethod.GET, uri, "");
	}

	private MvcTestResult crear(String cuerpo) {
		return pedir(HttpMethod.POST, "", cuerpo);
	}

	private static String item(UUID insumo, String cantidad, String unidad, String merma) {
		return "{\"ingredienteId\": \"%s\", \"cantidad\": %s, \"unidad\": \"%s\", \"merma\": %s}".formatted(insumo,
				cantidad, unidad, merma);
	}

	private static String plato(String nombre, String resto, String... items) {
		return "{\"nombre\": \"%s\", \"categoria\": \"PRINCIPALES\", \"porciones\": 1, %s \"items\": [%s]}"
			.formatted(nombre, resto, String.join(",", items));
	}

	private UUID creado(String cuerpo) {
		assertThat(crear(cuerpo)).hasStatus(201);
		return jdbc.sql("select id from public.platos where negocio_id = :n order by ctid desc limit 1")
			.param("n", resto)
			.query(UUID.class)
			.single();
	}

	private List<String> costosGuardados(UUID plato) {
		return jdbc
			.sql("select costo_porcion::text from public.historial_costos_plato where plato_id = :p order by fecha_registro")
			.param("p", plato)
			.query(String.class)
			.list();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	private void hayPlatos(int cuantos) {
		assertThat(ver("")).bodyJson().extractingPath("$.total").isEqualTo(cuantos);
	}

	@Test
	void cu21PlatoSinIngredientes() {
		rol("ENCARGADO");

		assertThat(crear("{\"nombre\": \" Flan   casero \", \"categoria\": \"POSTRES\", \"porciones\": 8}"))
			.hasStatus(201)
			.bodyJson()
			.isLenientlyEqualTo("""
					{"nombre": "Flan casero", "categoria": "POSTRES", "activo": true, "porciones": 8, "foto": null,
					 "margenObjetivo": 65.00,
					 "costos": {"costo": null, "costoPorPorcion": null, "precioSugerido": null, "items": []}}""");
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "platos": [{"nombre": "Flan casero", "costoPorPorcion": null, "conReceta": false}]}""");
	}

	@Test
	void cp08MilanesaNapolitanaDePuntaAPunta() {
		UUID carne = insumo("Carne vacuna (nalga)", Unidad.KG, "8400");
		String[] items = { item(insumo("Sal y condimentos", Unidad.KG, "8300"), "0.010", "KG", "0"),
				item(carne, "200", "G", "0"), item(insumo("Queso mozzarella", Unidad.KG, "6330"), "0.080", "KG", "0"),
				item(insumo("Papas", Unidad.KG, "1600"), "0.250", "KG", "20"),
				item(insumo("Jamón cocido", Unidad.KG, "9500"), "0.040", "KG", "0"),
				item(insumo("Aceite de oliva", Unidad.L, "4120"), "80", "ML", "0"),
				item(insumo("Huevos", Unidad.UNIDAD, "210"), "1", "UNIDAD", "0"),
				item(insumo("Pan rallado", Unidad.KG, "2400"), "0.050", "KG", "0"),
				item(insumo("Tomate perita", Unidad.KG, "1850"), "0.060", "KG", "0") };

		UUID id = creado(plato("Milanesa napolitana", "\"margenObjetivo\": 65,", items));

		assertThat(ver("/" + id)).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"nombre": "Milanesa napolitana", "costos": {"costo": 3820.00, "costoPorPorcion": 3820.00,
				 "precioSugerido": 10914.29}}""");
		// Primero los que más pesan.
		assertThat(ver("/" + id)).bodyJson().extractingPath("$.costos.items[0]").asMap()
			.containsEntry("nombre", "Carne vacuna (nalga)")
			.containsEntry("costo", 1680.00)
			.containsEntry("peso", 44.0)
			.containsEntry("unidad", "G")
			.containsEntry("unidadInsumo", "KG");
		assertThat(ver("/" + id)).bodyJson().extractingPath("$.costos.items[2]").asMap()
			.containsEntry("nombre", "Papas")
			.containsEntry("neta", 0.200)
			.containsEntry("costo", 400.00);
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"platos": [{"nombre": "Milanesa napolitana", "costoPorPorcion": 3820.00, "conReceta": true}]}""");
		assertThat(jdbc.sql("select costo_base_calculado || ' ' || precio_venta_sugerido from public.platos where id = :id")
			.param("id", id)
			.query(String.class)
			.single()).isEqualTo("3820.00 10914.29");
	}

	@ParameterizedTest
	@CsvSource({ "0", "95" })
	void cp071MargenesEnElLimite(String margen) {
		assertThat(crear(plato("Sopa", "\"margenObjetivo\": " + margen + ","))).hasStatus(201);
	}

	@ParameterizedTest
	@CsvSource({ "-1", "95.01", "95.001", "1e999999999" })
	void cp072MargenesFueraDeRango(String margen) {
		esError(crear(plato("Sopa", "\"margenObjetivo\": " + margen + ",")), 400,
				"El margen tiene que estar entre 0% y 95%.");
		hayPlatos(0);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			0.250 | 0      | 201 |
			0.250 | 99     | 201 |
			0.001 | 0      | 201 |
			0.250 | 100    | 400 | La merma tiene que estar entre 0% y 99%.
			0.250 | 99.001 | 400 | La merma tiene que estar entre 0% y 99%.
			0.250 | -1     | 400 | La merma tiene que estar entre 0% y 99%.
			0     | 0      | 400 | La cantidad tiene que ser mayor que cero.
			0.0004| 0      | 400 | La cantidad tiene que ser mayor que cero.
			-2    | 0      | 400 | La cantidad tiene que ser mayor que cero.
			null  | 0      | 400 | La cantidad tiene que ser mayor que cero.
			1e12  | 0      | 400 | Revisá los datos ingresados.
			""")
	void cp073a5MermaYCantidad(String cantidad, String merma, int estado, String mensaje) {
		UUID papas = insumo("Papas", Unidad.KG, "1600");
		MvcTestResult r = crear(plato("Papas fritas", "", item(papas, cantidad, "KG", merma)));

		assertThat(r).hasStatus(estado);
		if (mensaje != null) {
			esError(r, estado, mensaje);
			hayPlatos(0);
		}
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', textBlock = """
			{"nombre": "Sopa", "porciones": 0}                      | Las porciones tienen que ser 1 o más.
			{"nombre": "Sopa"}                                      | Las porciones tienen que ser 1 o más.
			{"nombre": "Sopa", "porciones": 1.5}                    | Las porciones tienen que ser 1 o más.
			{"nombre": "Sopa", "porciones": 1e999999999}            | Las porciones tienen que ser 1 o más.
			{"nombre": " ", "porciones": 1}                         | Escribí el nombre del plato.
			{"nombre": "Sopa", "porciones": 1, "categoria": "X"}    | Revisá los datos ingresados.
			{"nombre": "Sopa", "porciones": 1, "items": [{}]}       | Revisá los datos ingresados.
			""")
	void cp076RechazaDatosInvalidos(String cuerpo, String mensaje) {
		esError(crear(cuerpo), 400, mensaje);
		hayPlatos(0);
	}

	@Test
	void pc2RechazaUnidadesDeOtraMagnitudYCostosQueNoEntran() {
		UUID carne = insumo("Carne", Unidad.KG, "999999999");

		esError(crear(plato("Asado", "", item(carne, "1", "L", "0"))), 400, "Revisá los datos ingresados.");
		esError(crear(plato("Asado", "", item(carne, "999999", "KG", "0"))), 400, "Revisá los datos ingresados.");
		esError(crear("{\"nombre\": \"" + "a".repeat(121) + "\", \"porciones\": 1}"), 400,
				"El nombre puede tener hasta 120 caracteres.");
	}

	@Test
	void pc1SoloElDuenoCambiaElMargen() {
		UUID id = creado(plato("Risotto", "\"margenObjetivo\": 70,"));
		rol("ENCARGADO");

		esError(crear(plato("Sopa", "\"margenObjetivo\": 60,")), 403, NegocioActivo.ROL_INSUFICIENTE);
		esError(pedir(HttpMethod.PUT, "/" + id, plato("Risotto", "\"margenObjetivo\": 65,")), 403,
				NegocioActivo.ROL_INSUFICIENTE);
		for (String margen : new String[] { "", "\"margenObjetivo\": 70," }) {
			assertThat(pedir(HttpMethod.PUT, "/" + id, plato("Risotto de hongos", margen))).hasStatusOk()
				.bodyJson()
				.isLenientlyEqualTo("{\"nombre\": \"Risotto de hongos\", \"margenObjetivo\": 70.00}");
		}
	}

	@Test
	void pc1NombreRepetido() {
		creado(plato("Ñoquis de papá", ""));
		UUID otro = creado(plato("Sopa", ""));
		String repetido = "Ya tenés un plato con ese nombre.";

		esError(crear(plato("ñoquis de papa", "")), 409, repetido);
		esError(pedir(HttpMethod.PUT, "/" + otro, plato("ÑOQUIS DE PAPA", "")), 409, repetido);
		resto = negocio();
		assertThat(crear(plato("Ñoquis de papá", ""))).hasStatus(201);
	}

	@Test
	void cp11ElCocineroVeLaRecetaSinCostosNiPrecios() {
		UUID sal = insumo("Sal", Unidad.KG, "100");
		UUID papas = insumo("Papas", Unidad.KG, "1000");
		UUID carne = insumo("Áspic de carne", Unidad.KG, "8400");
		UUID id = creado(plato("Milanesa", "\"margenObjetivo\": 65,", item(sal, "2", "G", "0"),
				item(papas, "0.250", "KG", "20"), item(carne, "0.200", "KG", "0")));
		cambiarPrecio(id, "12500");
		jdbc.sql("update public.platos set ruta_foto = 'm.jpg' where id = :id").param("id", id).update();
		rol("COCINERO");

		// Estricto: un campo de más, aunque sea nulo, también falla.
		assertThat(ver("/" + id)).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				{"id": "%s", "nombre": "Milanesa", "categoria": "PRINCIPALES", "foto": "https://fotos/m.jpg",
				 "porciones": 1, "items": [
				   {"nombre": "Áspic de carne", "cantidad": 0.200, "unidad": "KG", "limpia": null},
				   {"nombre": "Papas", "cantidad": 0.250, "unidad": "KG", "limpia": 0.200},
				   {"nombre": "Sal", "cantidad": 2.000, "unidad": "G", "limpia": null}]}""".formatted(id));
		assertThat(ver("")).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				{"total": 1, "platos": [{"id": "%s", "nombre": "Milanesa", "categoria": "PRINCIPALES",
				  "foto": "https://fotos/m.jpg", "conReceta": true}]}""".formatted(id));
	}

	@Test
	void cp11ElCocineroSoloVeLosPlatosActivosYNoLosOrdenaPorMargen() {
		creado(plato("Sopa", ""));
		creado(plato("Flan", ""));
		UUID retirado = creado(plato("Guiso", "\"activo\": false,"));
		rol("COCINERO");

		assertThat(ver("")).bodyJson().extractingPath("$.platos[*].nombre").isEqualTo(List.of("Flan", "Sopa"));
		assertThat(ver("")).bodyJson().extractingPath("$.platos[*].conReceta").isEqualTo(List.of(false, false));
		assertThat(ver("?activo=false")).bodyJson().extractingPath("$.total").isEqualTo(2);
		assertThat(ver("?buscar=FLÁ&categoria=PRINCIPALES")).bodyJson().extractingPath("$.total").isEqualTo(1);
		assertThat(ver("?categoria=POSTRES")).bodyJson().extractingPath("$.total").isEqualTo(0);
		assertThat(ver("?tamano=1&pagina=2")).bodyJson()
			.extractingPath("$.platos[*].nombre")
			.isEqualTo(List.of("Sopa"));
		assertThat(ver("/" + retirado)).hasStatus(404);
		assertThat(ver("?orden=margen_asc")).hasStatus(403);
		assertThat(ver("/margenes")).hasStatus(403);
	}

	@Test
	void cp12ElCocineroNoVeRecetasDeOtroNegocio() {
		UUID ajeno = creado(plato("Sopa", ""));
		resto = negocio();
		rol("COCINERO");

		assertThat(ver("/" + ajeno)).hasStatus(404);
		assertThat(ver("")).bodyJson().extractingPath("$.total").isEqualTo(0);
	}

	@Test
	void cp11ElCocineroNoModificaPlatos() {
		UUID id = creado(plato("Sopa", ""));
		rol("COCINERO");

		for (MvcTestResult r : List.of(crear(plato("Otra", "")),
				pedir(HttpMethod.PUT, "/" + id, plato("Sopa", "")), pedir(HttpMethod.DELETE, "/" + id, ""),
				pedir(HttpMethod.POST, "/" + id + "/duplicar", ""), pedir(HttpMethod.POST, "/calculo", "{}"),
				pedir(HttpMethod.DELETE, "/" + id + "/foto", ""), foto(id, "\u00FF\u00D8\u00FF", 100))) {
			assertThat(r).hasStatus(403);
		}
	}

	@Test
	void cp12PlatosEInsumosDeOtroNegocioSon404() {
		UUID ajeno = creado(plato("Sopa", ""));
		UUID insumoAjeno = insumo("Sal", Unidad.KG, "100");
		resto = negocio();
		UUID propio = creado(plato("Guiso", ""));

		for (MvcTestResult r : List.of(ver("/" + ajeno), pedir(HttpMethod.PUT, "/" + ajeno, plato("X", "")),
				cambiarPrecio(ajeno, "100"),
				pedir(HttpMethod.DELETE, "/" + ajeno, ""), pedir(HttpMethod.POST, "/" + ajeno + "/duplicar", ""),
				pedir(HttpMethod.DELETE, "/" + ajeno + "/foto", ""), foto(ajeno, "\u00FF\u00D8\u00FF", 100),
				crear(plato("X", "", item(insumoAjeno, "1", "KG", "0"))),
				pedir(HttpMethod.PUT, "/" + propio, plato("X", "", item(insumoAjeno, "1", "KG", "0"))),
				pedir(HttpMethod.POST, "/calculo",
						"{\"items\": [" + item(insumoAjeno, "1", "KG", "0") + "]}"))) {
			assertThat(r).hasStatus(404);
		}
		hayPlatos(1);
		verify(almacen, never()).guardar(any(), anyString(), any(), any());
	}

	@Test
	void pc2ElCostoSeVeMientrasSeCargaSinGuardar() {
		UUID carne = insumo("Carne", Unidad.KG, "8400");
		UUID sal = insumo("Sal", Unidad.KG, "0");

		assertThat(pedir(HttpMethod.POST, "/calculo",
				"{\"porciones\": 1, \"margenObjetivo\": 65, \"items\": [" + item(carne, "0.200", "KG", "0") + "]}"))
			.hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"costo": 1680.00, "costoPorPorcion": 1680.00, "precioSugerido": 4800.00,
					 "items": [{"nombre": "Carne", "precio": 8400.00, "costo": 1680.00, "peso": 100.0}]}""");
		assertThat(pedir(HttpMethod.POST, "/calculo", "{\"items\": [" + item(carne, "1", "KG", "0") + ","
				+ item(carne, "null", "KG", "null") + "," + item(sal, "1", "KG", "0") + "]}"))
			.hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"costo": null, "costoPorPorcion": null, "precioSugerido": null,
					 "items": [{"costo": 8400.00}, {"costo": null, "precio": 8400.00}, {"costo": null, "precio": null}]}""");
		hayPlatos(0);
	}

	@Test
	void pc3ConUnInsumoSinPrecioElCostoQuedaIncompleto() {
		UUID carne = insumo("Carne", Unidad.KG, "8400");
		UUID sal = insumo("Sal", Unidad.KG, "0");
		String cuerpo = plato("Bife", "", item(carne, "1", "KG", "0"), item(sal, "0.010", "KG", "0"));

		UUID id = creado(cuerpo);

		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"platos": [{"costoPorPorcion": null, "conReceta": true}]}""");
		assertThat(costosGuardados(id)).isEmpty();
		precio(sal, "1000");
		assertThat(pedir(HttpMethod.PUT, "/" + id, cuerpo)).bodyJson()
			.extractingPath("$.costos.costo")
			.isEqualTo(8410.00);
		assertThat(costosGuardados(id)).containsExactly("8410.00");
	}

	@Test
	void pc3ElHistorialSoloSumaCuandoCambiaElCosto() {
		UUID carne = insumo("Carne", Unidad.KG, "8000");
		UUID id = creado(plato("Bife", "", item(carne, "1", "KG", "0")));

		pedir(HttpMethod.PUT, "/" + id, plato("Bife de chorizo", "", item(carne, "1000", "G", "10")));
		assertThat(costosGuardados(id)).containsExactly("8000.00");
		assertThat(pedir(HttpMethod.PUT, "/" + id, plato("Bife", "", item(carne, "0.5", "KG", "0"),
				item(carne, "0.25", "KG", "0"))))
			.hasStatusOk();
		assertThat(costosGuardados(id)).containsExactly("8000.00", "6000.00");
	}

	private MvcTestResult cambiarPrecio(UUID plato, String precio) {
		return pedir(HttpMethod.PUT, "/" + plato + "/precio-carta", "{\"precio\": " + precio + "}");
	}

	private UUID conPrecio(String nombre, String costo, String precio) {
		UUID id = creado(plato(nombre, "", item(insumo("Insumo de " + nombre, Unidad.KG, costo), "1", "KG", "0")));
		assertThat(cambiarPrecio(id, precio)).hasStatusOk();
		return id;
	}

	private List<String> historial(UUID plato) {
		return jdbc.sql("""
				select concat_ws(' ', costo_porcion, precio_carta, margen_real_pct)
				from public.historial_costos_plato where plato_id = :p order by fecha_registro""")
			.param("p", plato)
			.query(String.class)
			.list();
	}

	@Test
	void cp083y4FijarElPrecioMuestraElMargen() {
		UUID id = conPrecio("Milanesa", "3820", "12500");

		assertThat(ver("/" + id)).bodyJson().isLenientlyEqualTo("""
				{"precioCarta": 12500.00, "margen": {"real": 69.44, "foodCost": 30.56, "nivel": "EN_RANGO"}}""");
		assertThat(ver("/" + id)).bodyJson().extractingPath("$.precioDesde").isNotNull();
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"platos": [{"precioCarta": 12500.00, "margen": {"real": 69.44, "nivel": "EN_RANGO"}}]}""");
		assertThat(cambiarPrecio(id, "13500")).bodyJson().isLenientlyEqualTo("""
				{"precioCarta": 13500.00, "margen": {"real": 71.70, "foodCost": 28.30}}""");
	}

	@Test
	void cp084SimularNoGuarda() {
		UUID id = conPrecio("Milanesa", "3820", "12500");
		String receta = "\"porciones\": 1, \"margenObjetivo\": 65, \"items\": ["
				+ item(insumo("Carne", Unidad.KG, "3820"), "1", "KG", "0") + "]";

		assertThat(pedir(HttpMethod.POST, "/calculo",
				"{" + receta + ", \"precioCarta\": 12500, \"precioNuevo\": 13500}"))
			.hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"costo": 3820.00, "margen": {"real": 69.44, "foodCost": 30.56},
					 "simulado": {"real": 71.70, "foodCost": 28.30, "nivel": "EN_RANGO"}, "diferencia": 2.26}""");
		assertThat(pedir(HttpMethod.POST, "/calculo", "{" + receta + ", \"precioNuevo\": 13500}")).bodyJson()
			.isLenientlyEqualTo("{\"margen\": null, \"simulado\": {\"real\": 71.70}, \"diferencia\": null}");
		assertThat(ver("/" + id)).bodyJson().extractingPath("$.precioCarta").isEqualTo(12500.00);
	}

	@ParameterizedTest
	@CsvSource({ "0", "-1", "0.004", "null" })
	void pc5RechazaPreciosQueNoSonMayoresQueCero(String precio) {
		UUID id = creado(plato("Flan", ""));

		esError(cambiarPrecio(id, precio), 400, "El precio tiene que ser mayor que cero.");
		assertThat(cambiarPrecio(id, "1e999999999")).hasStatus(400);
		assertThat(ver("/" + id)).bodyJson().extractingPath("$.precioCarta").isNull();
	}

	@Test
	void pc5SoloElDuenoFijaElPrecio() {
		UUID id = conPrecio("Milanesa", "3820", "12500");

		rol("ENCARGADO");
		assertThat(cambiarPrecio(id, "13500")).hasStatus(403);
		assertThat(ver("/" + id)).bodyJson().isLenientlyEqualTo("""
				{"precioCarta": 12500.00, "margen": {"real": 69.44}}""");
		assertThat(ver("/margenes")).hasStatusOk();
		rol("COCINERO");
		assertThat(ver("/margenes")).hasStatus(403);
		assertThat(cambiarPrecio(id, "13500")).hasStatus(403);
	}

	@Test
	void pc5GuardarLaRecetaNoTocaElPrecioYElHistorialSumaSoloLosCambios() {
		UUID carne = insumo("Carne", Unidad.KG, "1000");
		UUID id = creado(plato("Bife", "", item(carne, "1", "KG", "0")));
		cambiarPrecio(id, "4000");
		cambiarPrecio(id, "4000.00");
		jdbc.sql("update public.platos set precio_carta_at = '2026-01-02T12:00:00Z' where id = :id")
			.param("id", id)
			.update();

		rol("ENCARGADO");
		assertThat(pedir(HttpMethod.PUT, "/" + id, plato("Bife", "", item(carne, "2", "KG", "0")))).bodyJson()
			.isLenientlyEqualTo("""
					{"precioCarta": 4000.00, "precioDesde": "2026-01-02T12:00:00Z",
					 "margen": {"real": 50.00, "nivel": "CRITICO"}}""");
		assertThat(historial(id)).containsExactly("1000.00", "1000.00 4000.00 75.00", "2000.00 4000.00 50.00");
	}

	@Test
	void pc5PrecioSinCostoYPrecioMenorQueElCosto() {
		UUID flan = creado(plato("Flan", ""));
		assertThat(cambiarPrecio(flan, "800")).bodyJson().isLenientlyEqualTo("""
				{"precioCarta": 800.00, "margen": null}""");
		assertThat(historial(flan)).isEmpty();

		UUID promo = conPrecio("Promo", "1000", "800");
		assertThat(ver("/" + promo)).bodyJson().extractingPath("$.margen.real").isEqualTo(-25.00);
		// El margen real no entra en su columna: se guarda el tope.
		assertThat(cambiarPrecio(promo, "1")).bodyJson().extractingPath("$.margen.real").isEqualTo(-99900.00);
		assertThat(historial(promo)).last().isEqualTo("1000.00 1.00 -999.99");
	}

	private List<String> nombres(String uri, String camino) {
		MvcTestResult r = ver(uri);
		assertThat(r).hasStatusOk();
		return JsonPath.read(new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), camino);
	}

	@Test
	void pc5PlatosConMenorYMayorMargen() {
		assertThat(nombres("/margenes", "$..nombre")).isEmpty();
		for (int i = 1; i <= 3; i++) {
			conPrecio("Plato " + i, i + "00", "1000");
		}
		assertThat(nombres("/margenes", "$.menores[*].nombre")).containsExactly("Plato 3", "Plato 2");
		assertThat(nombres("/margenes", "$.mayores[*].nombre")).containsExactly("Plato 1");

		for (int i = 4; i <= 8; i++) {
			conPrecio("Plato " + i, i + "00", "1000");
		}
		creado(plato("Sin precio", "", item(insumo("Sal", Unidad.KG, "1"), "1", "KG", "0")));
		cambiarPrecio(creado(plato("Sin costo", "")), "1000");
		jdbc.sql("update public.platos set activo = false where nombre = 'Plato 8' and negocio_id = :n")
			.param("n", resto)
			.update();

		assertThat(nombres("/margenes", "$.menores[*].nombre")).containsExactly("Plato 7", "Plato 6", "Plato 5");
		assertThat(nombres("/margenes", "$.mayores[*].nombre")).containsExactly("Plato 1", "Plato 2", "Plato 3");
		assertThat(nombres("?activo=true&orden=margen_asc&tamano=3", "$.platos[*].nombre"))
			.containsExactly("Plato 7", "Plato 6", "Plato 5");
		assertThat(ver("?activo=true&orden=margen_desc")).bodyJson().extractingPath("$.total").isEqualTo(7);
		assertThat(nombres("?orden=margen_desc", "$.platos[*].nombre")).startsWith("Plato 1", "Plato 2");
		assertThat(ver("?orden=otro")).hasStatus(400);
	}

	@Test
	void pc1UnPlatoInactivoConservaTodoYSeFiltra() {
		UUID carne = insumo("Carne", Unidad.KG, "8000");
		UUID salmon = creado(plato("Salmón grillado", "", item(carne, "1", "KG", "0")));
		creado(plato("Bife", ""));
		creado("{\"nombre\": \"Salmón ahumado\", \"categoria\": \"ENTRADAS\", \"porciones\": 1}");

		assertThat(ver("?buscar=salmon&categoria=PRINCIPALES&activo=true")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "platos": [{"nombre": "Salmón grillado", "categoria": "PRINCIPALES"}]}""");
		assertThat(pedir(HttpMethod.PUT, "/" + salmon,
				plato("Salmón grillado", "\"activo\": false,", item(carne, "1", "KG", "0"))))
			.bodyJson()
			.isLenientlyEqualTo("{\"activo\": false, \"costos\": {\"costo\": 8000.00}}");
		assertThat(costosGuardados(salmon)).hasSize(1);
		assertThat(ver("?buscar=salmon&categoria=PRINCIPALES&activo=true")).bodyJson().extractingPath("$.total")
			.isEqualTo(0);
		assertThat(ver("?activo=false")).bodyJson().extractingPath("$.total").isEqualTo(1);
		assertThat(ver("?tamano=2&pagina=2")).bodyJson().isLenientlyEqualTo("""
				{"total": 3, "platos": [{"nombre": "Salmón grillado"}]}""");
		assertThat(ver("?pagina=0")).hasStatus(400);
	}

	@Test
	void pc1DuplicarCopiaLaRecetaSinTocarElOriginal() {
		UUID carne = insumo("Carne", Unidad.KG, "8000");
		UUID original = creado(plato("Milanesa napolitana", "\"margenObjetivo\": 70, \"activo\": false,",
				item(carne, "200", "G", "5")));
		foto(original, "\u00FF\u00D8\u00FF", 100);
		cambiarPrecio(original, "9000");

		MvcTestResult copia = pedir(HttpMethod.POST, "/" + original + "/duplicar", "");
		assertThat(copia).hasStatus(201).bodyJson().isLenientlyEqualTo("""
				{"nombre": "Milanesa napolitana (copia)", "categoria": "PRINCIPALES", "activo": true, "foto": null,
				 "margenObjetivo": 70.00, "precioCarta": null, "precioDesde": null,
				 "costos": {"costo": 1600.00, "items": [{"nombre": "Carne", "cantidad": 200.000, "unidad": "G",
				   "merma": 5.00}]}}""");
		assertThat(pedir(HttpMethod.POST, "/" + original + "/duplicar", "")).bodyJson()
			.extractingPath("$.nombre")
			.isEqualTo("Milanesa napolitana (copia 2)");
		UUID primera = jdbc.sql("select id from public.platos where negocio_id = :n and nombre like '%(copia)'")
			.param("n", resto)
			.query(UUID.class)
			.single();
		pedir(HttpMethod.PUT, "/" + primera, plato("Milanesa chica", ""));
		assertThat(ver("/" + original)).bodyJson().extractingPath("$.costos.costo").isEqualTo(1600.00);
		assertThat(costosGuardados(primera)).containsExactly("1600.00");
	}

	@Test
	void pc1DuplicarUnNombreLargoLoRecorta() {
		UUID id = creado(plato("a".repeat(120), ""));

		assertThat(pedir(HttpMethod.POST, "/" + id + "/duplicar", "")).bodyJson()
			.extractingPath("$.nombre")
			.isEqualTo("a".repeat(112) + " (copia)");
	}

	@Test
	void pc1EliminarBorraRecetaHistorialYFoto() {
		UUID carne = insumo("Carne", Unidad.KG, "8000");
		UUID id = creado(plato("Bife", "", item(carne, "1", "KG", "0")));
		foto(id, "\u00FF\u00D8\u00FF", 100);
		String ruta = rutaFoto(id);

		assertThat(pedir(HttpMethod.DELETE, "/" + id, "")).hasStatus(204);

		assertThat(ver("/" + id)).hasStatus(404);
		assertThat(costosGuardados(id)).isEmpty();
		verify(almacen).borrar(Bucket.PLATOS, List.of(ruta));
		assertThat(ingredientes.buscar(resto, List.of(carne))).hasSize(1);
	}

	@Test
	void pc1NoEliminaUnPlatoConVentas() {
		UUID id = creado(plato("Bife", ""));
		jdbc.sql("insert into public.ventas (negocio_id, plato_id, cantidad, usuario_id) values (:n, :p, 3, :u)")
			.param("n", resto)
			.param("p", id)
			.param("u", ana)
			.update();

		esError(pedir(HttpMethod.DELETE, "/" + id, ""), 409,
				"No se puede eliminar porque tiene ventas registradas. Podés marcarlo como inactivo.");
		assertThat(ver("/" + id)).hasStatusOk();
	}

	private MvcTestResult foto(UUID plato, String inicio, int tamano) {
		byte[] datos = Arrays.copyOf(inicio.getBytes(StandardCharsets.ISO_8859_1), tamano);
		return mvc.put()
			.uri("/platos/" + plato + "/foto")
			.multipart()
			.file(new MockMultipartFile("foto", "foto.jpg", "image/jpeg", datos))
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	private String rutaFoto(UUID plato) {
		return (String) jdbc.sql("select ruta_foto from public.platos where id = :id")
			.param("id", plato)
			.query()
			.singleRow()
			.get("ruta_foto");
	}

	@Test
	void pc1FotoAgregarCambiarYQuitar() {
		UUID id = creado(plato("Bife", ""));

		assertThat(foto(id, "\u00FF\u00D8\u00FF", 10 * 1024 * 1024)).hasStatusOk();
		String primera = rutaFoto(id);
		assertThat(primera).startsWith(resto + "/").endsWith(".jpg");
		verify(almacen).guardar(eq(Bucket.PLATOS), eq(primera), any(), eq(TipoArchivo.JPG));
		assertThat(ver("")).bodyJson().extractingPath("$.platos[0].foto").isEqualTo("https://fotos/" + primera);

		assertThat(foto(id, "\u0089PNG\r\n\u001A\n", 100)).hasStatusOk();
		assertThat(rutaFoto(id)).endsWith(".png");
		verify(almacen).borrar(Bucket.PLATOS, List.of(primera));

		// Editar el plato no toca la foto.
		String segunda = rutaFoto(id);
		assertThat(pedir(HttpMethod.PUT, "/" + id, plato("Bife", ""))).bodyJson()
			.extractingPath("$.foto")
			.isEqualTo("https://fotos/" + segunda);
		assertThat(pedir(HttpMethod.DELETE, "/" + id + "/foto", "")).hasStatus(204);
		assertThat(rutaFoto(id)).isNull();
	}

	@Test
	void pc1FotoRechazadaConservaLaAnterior() {
		UUID id = creado(plato("Bife", ""));
		foto(id, "\u00FF\u00D8\u00FF", 100);
		String ruta = rutaFoto(id);
		String mensaje = "La foto debe ser JPG o PNG de hasta 10 MB.";

		esError(foto(id, "%PDF-1.7", 100), 400, mensaje);
		esError(foto(id, "<html>", 100), 400, mensaje);
		esError(foto(id, "\u00FF\u00D8\u00FF", 10 * 1024 * 1024 + 1), 400, mensaje);
		assertThat(rutaFoto(id)).isEqualTo(ruta);
	}

	@Test
	void pc1SinStorageLosPlatosSeVenSinFoto() {
		UUID id = creado(plato("Bife", ""));
		foto(id, "\u00FF\u00D8\u00FF", 100);
		String ruta = rutaFoto(id);
		when(almacen.enlaces(any(), anyCollection())).thenThrow(new NoDisponible("caído", null));
		doThrow(new NoDisponible("caído", null)).when(almacen).borrar(any(), anyList());
		doThrow(new NoDisponible("caído", null)).when(almacen).guardar(any(), anyString(), any(), any());

		assertThat(ver("")).hasStatusOk().bodyJson().extractingPath("$.platos[0].foto").isNull();
		assertThat(ver("/" + id)).hasStatusOk().bodyJson().extractingPath("$.foto").isNull();
		esError(foto(id, "\u00FF\u00D8\u00FF", 100), 503, "No pudimos subir la foto. Volvé a intentar.");
		assertThat(rutaFoto(id)).isEqualTo(ruta);
		assertThat(pedir(HttpMethod.DELETE, "/" + id, "")).hasStatus(204);
	}

	@Test
	void pc1SiStorageTardaLaListaNoEspera() {
		UUID id = creado(plato("Bife", ""));
		foto(id, "\u00FF\u00D8\u00FF", 100);
		when(almacen.enlaces(any(), anyCollection())).thenAnswer(i -> {
			Thread.sleep(20_000);
			return Map.of();
		});

		long inicio = System.nanoTime();
		assertThat(ver("")).hasStatusOk();
		assertThat(System.nanoTime() - inicio).isLessThan(8_000_000_000L);
	}

}
