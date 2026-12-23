package ar.com.scandalo.pc.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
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

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.NoDisponible;
import ar.com.scandalo.comun.archivos.TipoArchivo;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.servicio.LectorOcr;
import ar.com.scandalo.pc.servicio.ServicioCartas;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Importación de la carta con PostgreSQL; Storage y el lector, simulados (CU-24, PC-6, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class CartasIntegracionTest {

	private static final String JPG = "\u00FF\u00D8\u00FF";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private AlmacenArchivos almacen;

	@MockitoBean
	private LectorOcr lector;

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

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	private MvcTestResult subir(String inicio, int tamano) {
		return mvc.post()
			.uri("/cartas/importar")
			.multipart()
			.file(new MockMultipartFile("archivo", "carta.jpg", "image/jpeg",
					Arrays.copyOf(inicio.getBytes(StandardCharsets.ISO_8859_1), tamano)))
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	private MvcTestResult pedir(HttpMethod metodo, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri(uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult actual() {
		return pedir(HttpMethod.GET, "/cartas/actual", "");
	}

	private MvcTestResult confirmar(UUID id, String... platos) {
		return pedir(HttpMethod.POST, "/cartas/" + id + "/confirmar", "{\"platos\": [" + String.join(",", platos) + "]}");
	}

	private MvcTestResult descartar(UUID id) {
		return pedir(HttpMethod.DELETE, "/cartas/" + id, "");
	}

	private static String plato(String nombre, String categoria, String precio) {
		return "{\"nombre\": \"%s\", \"categoria\": \"%s\", \"precio\": %s}".formatted(nombre, categoria, precio);
	}

	private UUID enCola() {
		assertThat(subir(JPG, 100)).hasStatus(202);
		return tareas().getFirst();
	}

	private List<UUID> tareas() {
		return jdbc.sql("select id from public.tareas_ocr where negocio_id = :n order by created_at desc")
			.param("n", resto)
			.query(UUID.class)
			.list();
	}

	/** Lo que haría el servicio OCR. */
	private void terminar(UUID id, String estado, String error, String platos) {
		jdbc.sql("""
				update public.tareas_ocr set estado = :estado, error = :error, resultado = cast(:resultado as jsonb)
				where id = :id""")
			.param("id", id)
			.param("estado", estado)
			.param("error", error)
			.param("resultado", platos == null ? null : "{\"platos\": [" + platos + "]}")
			.update();
	}

	private UUID leida() {
		UUID id = enCola();
		terminar(id, "TERMINADA", null, """
				{"nombre": "Flan casero", "categoria": "POSTRES", "precio": "4500.00", "dudoso": false},
				{"nombre": "Pesca del d\u00EDa", "categoria": "PRINCIPALES", "precio": null, "dudoso": true}""");
		return id;
	}

	private List<String> platos() {
		return jdbc.sql("""
				select concat_ws('|', nombre, categoria, activo, rendimiento_porciones, margen_objetivo_pct,
				    coalesce(precio_carta::text, 'sin'), precio_carta_at is not null)
				from public.platos where negocio_id = :n order by nombre""")
			.param("n", resto)
			.query(String.class)
			.list();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje, String... detalles) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
		assertThat(r).bodyJson().extractingPath("$.detalles").isEqualTo(List.of(detalles));
	}

	@Test
	void pc6SubirLaCartaLaPoneEnLaCola() {
		assertThat(actual()).hasStatus(204);

		UUID id = enCola();

		assertThat(actual()).hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("{\"id\": \"%s\", \"estado\": \"LEYENDO\", \"motivo\": null, \"platos\": []}".formatted(id));
		assertThat(jdbc.sql("select tipo_documento || estado from public.tareas_ocr where id = :id")
			.param("id", id)
			.query(String.class)
			.single()).isEqualTo("MENUPENDIENTE");
		assertThat(pedir(HttpMethod.GET, "/comprobantes", "")).bodyJson().extractingPath("$.encontrados").isEqualTo(0);
		verify(almacen).guardar(eq(Bucket.COMPROBANTES), eq(resto + "/" + id + ".jpg"), any(), eq(TipoArchivo.JPG));
		verify(lector).despertar();
	}

	@ParameterizedTest
	@CsvSource({ "PK, 100", "'%PDF-1.7', 10485761" })
	void pc6ArchivoNoAdmitido(String inicio, int tamano) {
		esError(subir(inicio, tamano), 400, "El archivo debe ser JPG, PNG o PDF de hasta 10 MB.");
		assertThat(tareas()).isEmpty();
		verify(almacen, never()).guardar(any(), anyString(), any(), any());
	}

	@Test
	void pc6UnaSolaCartaEnCurso() {
		UUID id = enCola();
		esError(subir(JPG, 100), 409, ServicioCartas.EN_CURSO);
		terminar(id, "TERMINADA", null, "");
		esError(subir(JPG, 100), 409, ServicioCartas.EN_CURSO);
		assertThat(tareas()).containsExactly(id);
	}

	@Test
	void pc6UnaQueNoSePudoLeerSeReemplaza() {
		UUID id = enCola();
		terminar(id, "ERROR", "No pudimos leerlo", null);
		assertThat(actual()).bodyJson()
			.isLenientlyEqualTo("{\"estado\": \"CON_ERROR\", \"motivo\": \"No pudimos leerlo\", \"platos\": []}");

		UUID otra = enCola();

		assertThat(tareas()).containsExactly(otra).doesNotContain(id);
		verify(almacen).borrar(Bucket.COMPROBANTES, List.of(resto + "/" + id + ".jpg"));
	}

	@Test
	void pc6SinStorageNoQuedaNada() {
		doThrow(new NoDisponible("caído", null)).when(almacen).guardar(any(), anyString(), any(), any());
		doThrow(new NoDisponible("caído", null)).when(almacen).borrar(any(), anyList());
		esError(subir(JPG, 100), 503, "No pudimos subir los archivos. Revisá tu conexión y volvé a intentar.");
		assertThat(tareas()).isEmpty();
	}

	@Test
	void pc6RevisarConfirmarYNoRepetir() {
		UUID id = leida();
		assertThat(actual()).bodyJson().isLenientlyEqualTo("""
				{"estado": "POR_REVISAR", "platos": [
				  {"nombre": "Flan casero", "categoria": "POSTRES", "precio": 4500.00, "dudoso": false, "existente": false},
				  {"nombre": "Pesca del d\u00EDa", "categoria": "PRINCIPALES", "precio": null, "dudoso": true}]}""");
		assertThat(platos()).isEmpty();
		String[] revisados = { plato("  Flan   casero ", "POSTRES", "4500"), plato("Pesca", "PRINCIPALES", "null"),
				plato("Caf\u00E9", "", "1900.50") };

		assertThat(confirmar(id, revisados)).hasStatusOk().bodyJson().extractingPath("$.creados").isEqualTo(3);

		assertThat(platos()).containsExactly("Caf\u00E9|OTROS|t|1|65.00|1900.50|t", "Flan casero|POSTRES|t|1|65.00|4500.00|t",
				"Pesca|PRINCIPALES|t|1|65.00|sin|f");
		assertThat(actual()).hasStatus(204);
		verify(almacen).borrar(Bucket.COMPROBANTES, List.of(resto + "/" + id + ".jpg"));
		esError(confirmar(id, revisados), 404, ServicioCartas.NO_ESTA);
		assertThat(platos()).hasSize(3);
		assertThat(pedir(HttpMethod.GET, "/platos", "")).bodyJson().extractingPath("$.platos[0]").satisfies(p -> {
			assertThat(p.toString()).contains("conReceta=false").contains("precioCarta=1900.5");
		});
	}

	@Test
	void pc6LosQueYaExistenSeAvisanYNoCambian() {
		assertThat(confirmar(leida(), plato("FLAN CASERO", "POSTRES", "4000"))).hasStatusOk();
		UUID id = leida();
		assertThat(actual()).bodyJson().extractingPath("$.platos[*].existente").isEqualTo(List.of(true, false));

		esError(confirmar(id, plato("Budín", "POSTRES", "1"), plato("flan casero", "POSTRES", "9000")), 409,
				"Ya tenés un plato con ese nombre.", "platos[1].nombre");
		assertThat(platos()).containsExactly("FLAN CASERO|POSTRES|t|1|65.00|4000.00|t");
		// Es por negocio.
		resto = negocio();
		assertThat(confirmar(leida(), plato("Flan casero", "POSTRES", "1"))).hasStatusOk();
	}

	@Test
	void pc6SiUnoEstaMalNoSeCreaNinguno() {
		UUID id = leida();
		String bueno = plato("Budín", "POSTRES", "100");
		esError(confirmar(id, bueno, plato(" ", "", "1"), plato("Té", "", "1"), plato("", "", "0")), 400,
				"Escribí el nombre del plato.", "platos[1].nombre", "platos[3].nombre");
		esError(confirmar(id, bueno, plato("a".repeat(121), "", "1")), 400,
				"El nombre puede tener hasta 120 caracteres.", "platos[1].nombre");
		for (String precio : List.of("0", "-1", "1000000000000")) {
			esError(confirmar(id, bueno, plato("Té", "", precio)), 400, "El precio tiene que ser mayor que cero.",
					"platos[1].precio");
		}
		esError(confirmar(id, bueno, plato("Té", "", "1"), plato("BUDIN", "", "1")), 409, ServicioCartas.REPETIDO,
				"platos[0].nombre", "platos[2].nombre");
		assertThat(confirmar(id, plato("Té", "PIZZAS", "1"))).hasStatus(400);
		esError(confirmar(id), 400, ServicioCartas.SIN_PLATOS);
		assertThat(pedir(HttpMethod.POST, "/cartas/" + id + "/confirmar", "{}")).hasStatus(400);
		assertThat(confirmar(id, "null")).hasStatus(400);
		assertThat(platos()).isEmpty();
		assertThat(actual()).hasStatusOk();
	}

	@Test
	void pc6DoscientosPlatosDeUnaVez() {
		assertThat(confirmar(leida(), lista(201))).hasStatus(400);
		assertThat(confirmar(tareas().getFirst(), lista(200))).hasStatusOk();
		assertThat(platos()).hasSize(200);
	}

	private static String lista(int cuantos) {
		return IntStream.range(0, cuantos)
			.mapToObj(i -> plato("Plato " + i, "OTROS", "100"))
			.collect(Collectors.joining(","));
	}

	@Test
	void pc6SoloSeConfirmaLoLeido() {
		UUID id = enCola();
		esError(confirmar(id, plato("Té", "", "1")), 409, ServicioCartas.SIN_REVISAR);
	}

	@ParameterizedTest
	@ValueSource(booleans = { true, false })
	void pc6Descartar(boolean yaLeida) {
		UUID id = yaLeida ? leida() : enCola();
		assertThat(descartar(id)).hasStatus(204);
		assertThat(tareas()).isEmpty();
		assertThat(platos()).isEmpty();
		verify(almacen).borrar(Bucket.COMPROBANTES, List.of(resto + "/" + id + ".jpg"));
		assertThat(descartar(id)).hasStatus(404);
	}

	@ParameterizedTest
	@ValueSource(strings = { "ENCARGADO", "COCINERO" })
	void cp11SoloElDueno(String rol) {
		UUID id = leida();
		rol(rol);
		for (MvcTestResult r : List.of(subir(JPG, 100), actual(), confirmar(id, plato("T\u00E9", "", "1")),
				descartar(id))) {
			assertThat(r).hasStatus(403);
		}
		assertThat(tareas()).containsExactly(id);
	}

	@Test
	void cp12UnaCartaDeOtroNegocioEs404() {
		UUID ajena = leida();
		resto = negocio();
		assertThat(actual()).hasStatus(204);
		assertThat(confirmar(ajena, plato("Té", "", "1"))).hasStatus(404);
		assertThat(descartar(ajena)).hasStatus(404);
		// Tampoco sirve para tocar un comprobante propio: no es una carta.
		UUID tarea = jdbc.sql("""
				insert into public.tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo)
				values (:n, :u, 'COMPROBANTE', 'x') returning id""")
			.param("n", resto)
			.param("u", ana)
			.query(UUID.class)
			.single();
		assertThat(descartar(tarea)).hasStatus(404);
	}

}
