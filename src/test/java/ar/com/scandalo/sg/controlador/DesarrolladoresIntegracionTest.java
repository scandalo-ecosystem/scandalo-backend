package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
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
import ar.com.scandalo.sg.servicio.ClienteAuth;
import ar.com.scandalo.sg.servicio.ClienteAuth.Ingreso;
import ar.com.scandalo.sg.servicio.ServicioDesarrolladores;

/** Versión de prueba con el control prendido, con PostgreSQL y Supabase simulado (acceso-desarrolladores). */
@SpringBootTest(properties = "scandalo.acceso-desarrolladores=true")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DesarrolladoresIntegracionTest {

	private static final String PUERTA = "/acceso-desarrolladores";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private ClienteAuth clienteAuth;

	private final String dev = "dev-" + UUID.randomUUID() + "@ejemplo.com";

	private final String ajeno = "ajeno-" + UUID.randomUUID() + "@ejemplo.com";

	private final String sesion = UUID.randomUUID().toString();

	@BeforeEach
	void preparar() {
		jdbc.sql("delete from public.log_desarrolladores").update();
		jdbc.sql("insert into public.desarrolladores_aut (email) values (:e)").param("e", dev).update();
	}

	private MvcTestResult enviar(String uri, String cuerpo) {
		return mvc.post()
			.uri(uri)
			.header("User-Agent", "Navegador")
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult pasar(String email) {
		return enviar(PUERTA, "{\"email\": \"%s\"}".formatted(email));
	}

	private MvcTestResult conSesion(HttpMethod metodo, String uri, String email) {
		return mvc.method(metodo)
			.uri(uri)
			.header("User-Agent", "Navegador")
			.with(jwt().jwt(j -> j.subject(UUID.nameUUIDFromBytes(email.getBytes()).toString())
				.claim("email", email)
				.claim("session_id", sesion)
				.claim("app_metadata", Map.of("providers", List.of("google")))
				.claim("user_metadata", Map.of("consentimiento_at", "2026-12-22T00:00:00Z", "full_name", "Ana"))))
			.exchange();
	}

	private List<String> eventos(String email) {
		return jdbc.sql("""
				select evento || ' ' || navegador from public.log_desarrolladores
				where email = :e order by created_at""").param("e", email).query(String.class).list();
	}

	private void esRechazo(MvcTestResult r) {
		assertThat(r).hasStatus(403).bodyJson().isLenientlyEqualTo("""
				{"mensaje": "Este correo no está autorizado para usar la versión de prueba.",
				 "detalles": ["desarrollador_no_autorizado"]}""");
	}

	@Test
	void informaQueElControlEstaPrendido() {
		assertThat(mvc.get().uri(PUERTA)).hasStatusOk().bodyJson().isLenientlyEqualTo("{\"activo\": true}");
	}

	@Test
	void unCorreoAutorizadoPasaSinImportarLasMayusculasYNoIniciaSesion() {
		assertThat(pasar(dev.toUpperCase())).hasStatus(204).body().isEmpty();
		assertThat(pasar(dev)).hasStatus(204);
		assertThat(eventos(dev)).as("una vez por minuto").containsExactly("PASO Navegador");
		assertThat(mvc.get().uri("/me")).hasStatus(401);
	}

	@Test
	void unCorreoAjenoOInactivoNoPasa() {
		esRechazo(pasar(ajeno));
		assertThat(eventos(ajeno)).containsExactly("RECHAZADO Navegador");
		jdbc.sql("update public.desarrolladores_aut set activo = false where email = :e").param("e", dev).update();
		esRechazo(pasar(dev));
	}

	@Test
	void lasRutasPublicasControlanElCorreoAntesDeLlamarASupabase() {
		String clave = "\", \"contrasena\": \"clave1234\", \"nombre\": \"A\", \"aceptaDocumentos\": true}";
		esRechazo(enviar("/auth/ingresar", "{\"email\": \"" + ajeno + clave));
		esRechazo(enviar("/auth/registrar", "{\"email\": \"" + ajeno + clave));
		esRechazo(enviar("/auth/recuperar", "{\"email\": \"" + ajeno + "\"}"));
		esRechazo(enviar("/auth/reenviar-verificacion", "{\"email\": \"" + ajeno + "\"}"));
		verifyNoInteractions(clienteAuth);
	}

	@Test
	void unDesarrolladorIngresaConSuContrasena() {
		when(clienteAuth.ingresar(any(), any()))
			.thenReturn(new Ingreso(ClienteAuth.Resultado.CORRECTO, new ClienteAuth.Sesion("a", "r", Instant.EPOCH, UUID.randomUUID())));
		assertThat(enviar("/auth/ingresar", "{\"email\": \"" + dev + "\", \"contrasena\": \"clave1234\"}"))
			.hasStatusOk();
	}

	@Test
	void conSesionAjenaNoRecibeDatosPeroPuedeCerrarla() {
		for (String uri : new String[] { "/me", "/me/negocios", "/me/consentimiento", "/negocio" }) {
			esRechazo(conSesion(HttpMethod.GET, uri, ajeno));
		}
		assertThat(eventos(ajeno)).containsOnly("SOLICITUD_RECHAZADA Navegador");
		assertThat(conSesion(HttpMethod.POST, "/auth/salir", ajeno)).hasStatus(204);
	}

	@Test
	void anotaElIngresoUnaVezPorSesionYQuitarAlDesarrolladorCortaElAcceso() {
		assertThat(conSesion(HttpMethod.GET, "/me", dev)).hasStatusOk();
		assertThat(conSesion(HttpMethod.GET, "/me/negocios", dev)).hasStatusOk();
		assertThat(eventos(dev)).containsExactly("INGRESO Navegador");

		jdbc.sql("update public.desarrolladores_aut set activo = false where email = :e").param("e", dev).update();
		esRechazo(conSesion(HttpMethod.GET, "/me/negocios", dev));
	}

	@Test
	void despuesDe10RechazosPorMinutoNoAnotaMasPeroLosAutorizadosPasan() {
		for (int i = 0; i < 10; i++) {
			assertThat(pasar(ajeno)).hasStatus(403);
		}
		assertThat(pasar(ajeno)).hasStatus(429)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(ServicioDesarrolladores.DEMASIADOS_INTENTOS);
		esRechazo(conSesion(HttpMethod.GET, "/me", ajeno));
		assertThat(eventos(ajeno)).hasSize(10);
		assertThat(pasar(dev)).hasStatus(204);
	}

	@Test
	void borraLosRegistrosDeMasDe90Dias() {
		jdbc.sql("""
				insert into public.log_desarrolladores (email, evento, created_at)
				values (:e, 'PASO', now() - interval '91 days'), (:e, 'PASO', now() - interval '89 days')""")
			.param("e", ajeno)
			.update();
		pasar(dev);
		assertThat(jdbc.sql("select count(*) from public.log_desarrolladores where email = :e")
			.param("e", ajeno)
			.query(Integer.class)
			.single()).isEqualTo(1);
	}

}
