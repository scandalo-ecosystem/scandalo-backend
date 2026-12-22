package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.UUID;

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
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.servicio.AdministradorCuentas;
import ar.com.scandalo.sg.servicio.ClienteAuth;
import ar.com.scandalo.sg.servicio.ClienteAuth.Ingreso;
import ar.com.scandalo.sg.servicio.ClienteAuth.Resultado;
import ar.com.scandalo.sg.servicio.ServicioPerfil;

/** Perfil y baja de la cuenta de punta a punta, con PostgreSQL y Supabase simulado (CU-06, SG-7). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PerfilIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private ClienteAuth clienteAuth;

	@MockitoBean
	private AdministradorCuentas cuentas;

	private UUID ana;

	private String correo;

	@BeforeEach
	void preparar() {
		ana = usuario();
		correo = ana + "@ejemplo.com";
	}

	private UUID usuario() {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, id + "@ejemplo.com", "Ana", Instant.now());
		return id;
	}

	private UUID negocio(UUID dueno, String nombre) {
		return negocios.crearConDueno(dueno, new NuevoNegocio(nombre, Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
	}

	private void sumar(UUID usuario, UUID negocio, String rol) {
		jdbc.sql("insert into public.usuario_negocios (usuario_id, negocio_id, rol) values (:u, :n, :r)")
			.param("u", usuario)
			.param("n", negocio)
			.param("r", rol)
			.update();
	}

	private MvcTestResult pedir(HttpMethod metodo, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri(uri)
			.with(jwt().jwt(j -> j.tokenValue("propio").subject(ana.toString())
				.claim("email", correo)
				.claim("user_metadata", java.util.Map.of("consentimiento_at", "2026-12-22T12:00:00Z"))))
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult ver(String uri) {
		return pedir(HttpMethod.GET, uri, "");
	}

	private MvcTestResult baja(String email) {
		return pedir(HttpMethod.DELETE, "/me", "{\"email\": \"" + email + "\"}");
	}

	@Test
	void sg7CambiaElNombreYElResumen() {
		assertThat(pedir(HttpMethod.PATCH, "/me", "{\"nombre\": \"Ana Pérez\"}")).hasStatus(204);
		assertThat(pedir(HttpMethod.PATCH, "/me", "{\"recibeResumen\": false}")).hasStatus(204);

		assertThat(ver("/me/perfil")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"nombre": "Ana Pérez", "email": "%s", "recibeResumen": false, "negocios": [], "unicoDuenoDe": []}"""
			.formatted(correo));
	}

	@Test
	void sg7LosDatosNoIncluyenAOtrasPersonas() {
		UUID otra = usuario();
		UUID compartido = negocio(otra, "Compartido");
		negocio(otra, "Ajeno");
		sumar(ana, compartido, "COCINERO");

		MvcTestResult r = ver("/me/datos");

		assertThat(r).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"correo": "%s", "negocios": [{"nombre": "Compartido", "rol": "Cocinero"}]}""".formatted(correo));
		assertThat(r).bodyText().doesNotContain(otra.toString()).doesNotContain("Ajeno");
	}

	@Test
	void sg31CincoContrasenasActualesIncorrectasBloquean() {
		when(clienteAuth.ingresar(any(), any())).thenReturn(new Ingreso(Resultado.CREDENCIALES_INVALIDAS, null));
		String cuerpo = "{\"actual\": \"Otra2026\", \"nueva\": \"Cocina2027\"}";

		for (int i = 0; i < 4; i++) {
			assertThat(pedir(HttpMethod.POST, "/me/contrasena", cuerpo)).hasStatus(400)
				.bodyJson()
				.extractingPath("$.mensaje")
				.isEqualTo(ServicioPerfil.CONTRASENA_ACTUAL_INCORRECTA);
		}
		assertThat(pedir(HttpMethod.POST, "/me/contrasena", cuerpo)).hasStatus(423);
		verify(clienteAuth, never()).cambiarContrasena(any(), any());
	}

	@Test
	void sg7UnicoDuenoEs409YNoCambiaNada() {
		negocio(ana, "Donato Resto");

		assertThat(ver("/me/perfil")).bodyJson().extractingPath("$.unicoDuenoDe[0]").isEqualTo("Donato Resto");
		assertThat(baja(correo)).hasStatus(409);
		assertThat(ver("/me/negocios")).bodyJson().extractingPath("$.length()").isEqualTo(1);
		verify(cuentas, never()).eliminar(any());
	}

	@Test
	void sg7ConOtroDuenoSePuedeYElNegocioSigue() {
		UUID otra = usuario();
		UUID n = negocio(ana, "Donato Resto");
		sumar(otra, n, "DUENO");

		assertThat(baja(correo)).hasStatus(204);

		assertThat(negocios.buscar(otra, n)).isPresent();
		assertThat(negocios.delUsuario(ana)).isEmpty();
	}

	@Test
	void sg7LaBajaBorraLosDatosYElTokenVigenteRecibe401() {
		assertThat(baja(correo)).hasStatus(204);
		verify(cuentas).eliminar(ana);

		for (String uri : new String[] { "/me", "/me/perfil", "/me/negocios", "/me/datos" }) {
			assertThat(ver(uri)).hasStatus(401);
		}
		assertThat(jdbc.sql("select nombre || '|' || email || '|' || recibe_resumen from public.usuarios where id = :id")
			.param("id", ana)
			.query(String.class)
			.single()).isEqualTo("Cuenta eliminada|eliminada-" + ana + "@cuenta.invalid|false");
	}

	@Test
	void sg7ElCorreoSePuedeVolverARegistrar() {
		assertThat(baja(correo)).hasStatus(204);

		assertThat(usuarios.existeCorreo(correo)).isFalse();
		usuarios.insertar(UUID.randomUUID(), correo, "Ana de nuevo", Instant.now());
		assertThat(usuarios.existeCorreo(correo)).isTrue();
	}

	@Test
	void sg7SiSupabaseFallaNoQuedaUnaBajaAMedias() {
		UUID n = negocio(usuario(), "Compartido");
		sumar(ana, n, "COCINERO");
		doThrow(new ErrorDeNegocio(503, ServicioPerfil.BAJA_NO_DISPONIBLE)).when(cuentas).eliminar(ana);

		assertThat(baja(correo)).hasStatus(503);

		assertThat(ver("/me/perfil")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"nombre": "Ana", "email": "%s", "negocios": [{"nombre": "Compartido"}]}""".formatted(correo));
	}

	@Test
	void sg7OtroCorreoEs400YSinTokenEs401() {
		assertThat(baja("otra@ejemplo.com")).hasStatus(400);
		assertThat(mvc.delete().uri("/me")).hasStatus(401);
		assertThat(mvc.get().uri("/me/datos")).hasStatus(401);
	}

	/** La web pide /me y /me/perfil a la vez: las dos encuentran la fila faltante y la quieren crear. */
	@Test
	void primerasSolicitudesSimultaneasNoFallanAlCrearLaFila() throws Exception {
		try (var hilos = java.util.concurrent.Executors.newFixedThreadPool(8)) {
			for (int vuelta = 0; vuelta < 10; vuelta++) {
				ana = UUID.randomUUID();
				correo = ana + "@ejemplo.com";
				var pedidos = java.util.stream.IntStream.range(0, 8)
					.<java.util.concurrent.Callable<Integer>>mapToObj(
							i -> () -> ver(i % 2 == 0 ? "/me" : "/me/perfil").getResponse().getStatus())
					.toList();
				for (var r : hilos.invokeAll(pedidos)) {
					assertThat(r.get()).isEqualTo(200);
				}
			}
		}
	}

}
