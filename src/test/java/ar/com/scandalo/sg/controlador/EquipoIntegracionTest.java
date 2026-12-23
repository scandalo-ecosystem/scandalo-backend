package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.correo.CanalCorreo;
import ar.com.scandalo.comun.correo.CanalCorreo.Correo;
import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.servicio.ServicioEquipo;

/** Usuarios del negocio: invitar, aceptar, roles y accesos (CU-05, SG-6, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class EquipoIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private CanalCorreo canal;

	private final List<Correo> correos = new CopyOnWriteArrayList<>();

	private UUID donato;

	private UUID resto;

	@BeforeEach
	void preparar() {
		when(canal.configurado()).thenReturn(true);
		doAnswer(i -> correos.add(i.getArgument(0))).when(canal).enviar(any());
		donato = usuario("Donato");
		resto = negocio(donato, Plan.AVANZADO);
	}

	private UUID usuario(String nombre) {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, correo(id), nombre, Instant.now());
		return id;
	}

	private static String correo(UUID id) {
		return id + "@ejemplo.com";
	}

	private UUID negocio(UUID dueno, Plan plan) {
		return negocios.crearConDueno(dueno, new NuevoNegocio("Donato Resto", Rubro.BAR, null, Moneda.ARS, plan));
	}

	private UUID sumar(String nombre, String rol) {
		UUID id = usuario(nombre);
		jdbc.sql("insert into public.usuario_negocios (usuario_id, negocio_id, rol) values (:u, :n, :r)")
			.param("u", id)
			.param("n", resto)
			.param("r", rol)
			.update();
		return id;
	}

	private MvcTestResult pedir(UUID quien, HttpMethod metodo, String ruta, String cuerpo) {
		return pedirEn(quien, resto, metodo, "/negocios/" + resto + ruta, cuerpo);
	}

	private MvcTestResult pedirEn(UUID quien, UUID activo, HttpMethod metodo, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri(uri)
			.header(NegocioActivo.CABECERA, activo)
			.with(jwt().jwt(j -> j.subject(quien.toString())
				.claim("email", correo(quien))
				.claim("user_metadata", Map.of("consentimiento_at", "2026-12-22T12:00:00Z"))))
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult invitar(String email, String rol) {
		return pedir(donato, HttpMethod.POST, "/invitaciones",
				"{\"email\": \"%s\", \"rol\": \"%s\"}".formatted(email, rol));
	}

	private MvcTestResult lista(UUID quien) {
		return pedir(quien, HttpMethod.GET, "/usuarios", "");
	}

	private MvcTestResult aceptar(UUID quien, String token) {
		return pedirEn(quien, resto, HttpMethod.POST, "/invitaciones/aceptar", "{\"token\": \"" + token + "\"}");
	}

	private MvcTestResult ver(String token) {
		return mvc.post()
			.uri("/invitaciones/ver")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"token\": \"" + token + "\"}")
			.exchange();
	}

	private String ultimoToken() {
		String texto = correos.getLast().texto();
		return texto.substring(texto.indexOf('#') + 1).split("\\s")[0];
	}

	private UUID invitacion() {
		return jdbc.sql("select id from public.invitaciones where negocio_id = :n and estado = 'PENDIENTE'")
			.param("n", resto)
			.query(UUID.class)
			.single();
	}

	private void vencer() {
		jdbc.sql("update public.invitaciones set vence_at = now() - interval '1 minute' where negocio_id = :n")
			.param("n", resto)
			.update();
	}

	private List<String> roles() {
		return jdbc.sql("select rol from public.usuario_negocios where negocio_id = :n order by rol")
			.param("n", resto)
			.query(String.class)
			.list();
	}

	private static void falla(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	@Test
	void sg6ListaPersonasInvitacionesYLugares() {
		sumar("Laura", "ENCARGADO");
		sumar("Martín", "COCINERO");
		assertThat(invitar("Pablo.Sosa@correo.com", "COCINERO")).hasStatus(201).bodyJson().isEqualTo("{\"enviado\": true}");

		assertThat(lista(donato)).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"personas": [{"nombre": "Donato", "rol": "DUENO", "vos": true}, {"nombre": "Laura", "vos": false},
				 {"nombre": "Martín"}],
				 "invitaciones": [{"email": "pablo.sosa@correo.com", "rol": "COCINERO", "dias": 7}],
				 "ocupados": 4, "maximo": 5}""");
		assertThat(correos).singleElement().satisfies(c -> {
			assertThat(c.direccion()).isEqualTo("pablo.sosa@correo.com");
			assertThat(c.texto()).contains("Donato te invitó a trabajar en Donato Resto como Cocinero.");
		});
		assertThat(jdbc.sql("select token from public.invitaciones where negocio_id = :n").param("n", resto)
			.query(String.class).single()).isNotEqualTo(ultimoToken());
	}

	@Test
	void sg6SoloElDuenoConPlanAvanzado() {
		UUID laura = sumar("Laura", "ENCARGADO");
		falla(lista(laura), 403, NegocioActivo.ROL_INSUFICIENTE);
		assertThat(pedir(laura, HttpMethod.POST, "/invitaciones", "{\"email\": \"a@b.com\", \"rol\": \"ENCARGADO\"}"))
			.hasStatus(403);
		assertThat(pedir(laura, HttpMethod.PUT, "/usuarios/" + laura, "{\"rol\": \"DUENO\"}")).hasStatus(403);
		assertThat(pedir(laura, HttpMethod.DELETE, "/usuarios/" + donato, "")).hasStatus(403);

		UUID basico = negocio(donato, Plan.BASICO);
		falla(pedirEn(donato, basico, HttpMethod.GET, "/negocios/" + basico + "/usuarios", ""), 403,
				NegocioActivo.PLAN_AVANZADO);
	}

	@Test
	void cp12NoSeVeNiSeTocaOtroNegocio() {
		UUID ajeno = usuario("Otro");
		UUID suyo = negocio(ajeno, Plan.AVANZADO);
		invitar("pablo@correo.com", "COCINERO");
		UUID invitacion = invitacion();
		UUID laura = sumar("Laura", "ENCARGADO");

		assertThat(pedirEn(ajeno, suyo, HttpMethod.GET, "/negocios/" + resto + "/usuarios", "")).hasStatus(404);
		assertThat(pedirEn(ajeno, resto, HttpMethod.GET, "/negocios/" + resto + "/usuarios", "")).hasStatus(403);
		String base = "/negocios/" + suyo;
		assertThat(pedirEn(ajeno, suyo, HttpMethod.DELETE, base + "/invitaciones/" + invitacion, "")).hasStatus(404);
		assertThat(pedirEn(ajeno, suyo, HttpMethod.POST, base + "/invitaciones/" + invitacion + "/reenviar", ""))
			.hasStatus(404);
		assertThat(pedirEn(ajeno, suyo, HttpMethod.DELETE, base + "/usuarios/" + laura, "")).hasStatus(404);
		assertThat(pedirEn(ajeno, suyo, HttpMethod.PUT, base + "/usuarios/" + laura, "{\"rol\": \"DUENO\"}"))
			.hasStatus(404);
		assertThat(roles()).containsExactly("DUENO", "ENCARGADO");
	}

	@Test
	void cu05InvitacionesQueNoValen() {
		UUID laura = sumar("Laura", "ENCARGADO");
		falla(invitar(correo(laura).toUpperCase(), "COCINERO"), 409, ServicioEquipo.YA_PERTENECE);
		falla(invitar("a@b.com", "DUENO"), 400, ServicioEquipo.ROL_NO_INVITABLE);
		assertThat(invitar("no es un correo", "COCINERO")).hasStatus(400);
		assertThat(invitar("a@b.com", "OTRO")).hasStatus(400);

		assertThat(invitar("a@b.com", "COCINERO")).hasStatus(201);
		falla(invitar("A@b.com", "ENCARGADO"), 409, ServicioEquipo.YA_INVITADA);
		assertThat(correos).hasSize(1);
	}

	@Test
	void cu05ElLimiteCuentaLasInvitacionesVigentes() {
		sumar("Laura", "ENCARGADO");
		sumar("Martín", "COCINERO");
		invitar("uno@correo.com", "COCINERO");
		UUID uno = invitacion();
		assertThat(invitar("dos@correo.com", "COCINERO")).hasStatus(201);

		falla(invitar("tres@correo.com", "COCINERO"), 409, ServicioEquipo.LIMITE);
		assertThat(pedir(donato, HttpMethod.POST, "/invitaciones/" + uno + "/reenviar", "")).hasStatusOk();

		assertThat(pedir(donato, HttpMethod.DELETE, "/invitaciones/" + uno, "")).hasStatus(204);
		assertThat(invitar("tres@correo.com", "COCINERO")).hasStatus(201);

		vencer();
		assertThat(lista(donato)).bodyJson().extractingPath("$.ocupados").isEqualTo(3);
		assertThat(lista(donato)).bodyJson().extractingPath("$.invitaciones[0].dias").isEqualTo(0);
	}

	@Test
	void cu05VencidaSeReenviaConOtroEnlace() {
		UUID pablo = usuario("Pablo");
		invitar(correo(pablo), "COCINERO");
		String viejo = ultimoToken();
		vencer();
		falla(ver(viejo), 404, ServicioEquipo.NO_DISPONIBLE);
		falla(aceptar(pablo, viejo), 404, ServicioEquipo.NO_DISPONIBLE);

		assertThat(pedir(donato, HttpMethod.POST, "/invitaciones/" + invitacion() + "/reenviar", "")).hasStatusOk();
		assertThat(ver(viejo)).hasStatus(404);
		assertThat(ver(ultimoToken())).hasStatusOk();

		vencer();
		assertThat(invitar(correo(pablo), "ENCARGADO")).hasStatus(201);
		assertThat(aceptar(pablo, ultimoToken())).hasStatusOk();
	}

	@Test
	void cu05AceptaUnaSolaVezConElRolOfrecido() {
		UUID pablo = usuario("Pablo");
		invitar(correo(pablo), "COCINERO");
		assertThat(pedir(donato, HttpMethod.PUT, "/invitaciones/" + invitacion(), "{\"rol\": \"ENCARGADO\"}"))
			.hasStatus(204);
		String token = ultimoToken();

		MvcTestResult oferta = ver(token);
		assertThat(oferta).hasStatusOk().bodyJson().isLenientlyEqualTo("{\"negocio\": \"Donato Resto\", \"rol\": \"ENCARGADO\"}");
		assertThat(oferta).bodyText().doesNotContain(correo(pablo)).contains("•••@ejemplo.com");

		assertThat(aceptar(pablo, token)).hasStatusOk().bodyJson().extractingPath("$.negocioId")
			.isEqualTo(resto.toString());
		assertThat(roles()).containsExactly("DUENO", "ENCARGADO");
		falla(aceptar(pablo, token), 404, ServicioEquipo.NO_DISPONIBLE);
	}

	@Test
	void cu05OtroCorreoNoEntra() {
		UUID pablo = usuario("Pablo");
		UUID intruso = usuario("Intruso");
		invitar(correo(pablo), "COCINERO");

		assertThat(aceptar(intruso, ultimoToken())).hasStatus(403)
			.bodyJson()
			.extractingPath("$.mensaje")
			.asString()
			.startsWith(ServicioEquipo.OTRO_CORREO)
			.doesNotContain(correo(pablo));
		assertThat(roles()).containsExactly("DUENO");
		assertThat(ver("inventado")).hasStatus(404);
	}

	@Test
	void sg8SinPlanAvanzadoLaInvitacionNoSirve() {
		UUID pablo = usuario("Pablo");
		invitar(correo(pablo), "COCINERO");
		jdbc.sql("update public.negocios set plan = 'BASICO' where id = :n").param("n", resto).update();

		assertThat(ver(ultimoToken())).hasStatus(404);
		assertThat(aceptar(pablo, ultimoToken())).hasStatus(404);
	}

	@Test
	void cu05SiFallaElCorreoQuedaPendiente() {
		doThrow(new CorreoNoEnviado("caído", true)).when(canal).enviar(any());
		assertThat(invitar("a@b.com", "COCINERO")).hasStatus(201).bodyJson().isEqualTo("{\"enviado\": false}");
		when(canal.configurado()).thenReturn(false);
		assertThat(pedir(donato, HttpMethod.POST, "/invitaciones/" + invitacion() + "/reenviar", "")).bodyJson()
			.isEqualTo("{\"enviado\": false}");
	}

	@Test
	void topeDeEnviosPorDia() {
		invitar("a@b.com", "COCINERO");
		String reenviar = "/invitaciones/" + invitacion() + "/reenviar";
		IntStream.range(1, 20).forEach(i -> assertThat(pedir(donato, HttpMethod.POST, reenviar, "")).hasStatusOk());
		falla(pedir(donato, HttpMethod.POST, reenviar, ""), 429, ServicioEquipo.DEMASIADOS);
	}

	@Test
	void s1CambiarElRolValeEnseguida() {
		UUID martin = sumar("Martín", "COCINERO");
		assertThat(pedir(donato, HttpMethod.PUT, "/usuarios/" + martin, "{\"rol\": \"DUENO\"}")).hasStatus(204);
		assertThat(lista(martin)).hasStatusOk();

		assertThat(pedir(martin, HttpMethod.PUT, "/usuarios/" + donato, "{\"rol\": \"ENCARGADO\"}")).hasStatus(204);
		assertThat(lista(donato)).hasStatus(403);
		assertThat(pedir(martin, HttpMethod.PUT, "/usuarios/" + UUID.randomUUID(), "{\"rol\": \"DUENO\"}")).hasStatus(404);
	}

	@Test
	void s2QuitarElAccesoValeEnseguida() {
		UUID laura = sumar("Laura", "ENCARGADO");
		assertThat(pedir(donato, HttpMethod.DELETE, "/usuarios/" + laura, "")).hasStatus(204);

		assertThat(pedirEn(laura, resto, HttpMethod.GET, "/negocio", "")).hasStatus(403);
		assertThat(pedirEn(laura, resto, HttpMethod.GET, "/me/negocios", "")).bodyJson().isEqualTo("[]");
	}

	@Test
	void e4ElUnicoDuenoNoSeVa() {
		sumar("Laura", "ENCARGADO");
		falla(pedir(donato, HttpMethod.DELETE, "/usuarios/" + donato, ""), 409, ServicioEquipo.UNICO_DUENO);
		falla(pedir(donato, HttpMethod.PUT, "/usuarios/" + donato, "{\"rol\": \"COCINERO\"}"), 409,
				ServicioEquipo.UNICO_DUENO);
	}

	@Test
	void dosDuenosALaVezDejanUno() {
		UUID martin = sumar("Martín", "DUENO");
		ala(() -> pedir(donato, HttpMethod.DELETE, "/usuarios/" + martin, ""),
				() -> pedir(martin, HttpMethod.DELETE, "/usuarios/" + donato, ""));
		assertThat(roles()).containsExactly("DUENO");
	}

	@Test
	void dosInvitacionesALaVezNoPasanElLimite() {
		sumar("Laura", "ENCARGADO");
		sumar("Martín", "COCINERO");
		sumar("Eva", "COCINERO");
		ala(() -> invitar("uno@correo.com", "COCINERO"), () -> invitar("dos@correo.com", "COCINERO"));
		assertThat(lista(donato)).bodyJson().extractingPath("$.ocupados").isEqualTo(5);
	}

	@SafeVarargs
	private static void ala(Supplier<MvcTestResult>... pedidos) {
		List<CompletableFuture<MvcTestResult>> todos = Stream.of(pedidos).map(CompletableFuture::supplyAsync).toList();
		todos.forEach(CompletableFuture::join);
	}

}
