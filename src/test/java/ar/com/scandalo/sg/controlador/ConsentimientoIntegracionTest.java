package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.HashMap;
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
import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.Consentimientos;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.servicio.AdministradorCuentas;
import ar.com.scandalo.sg.servicio.ClienteAuth;

/** Primer ingreso con Google, con PostgreSQL y Supabase simulado (CU-01 S-2, SG-1.2, CP-02.1). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ConsentimientoIntegracionTest {

	private static final String FOTO = "https://lh3.googleusercontent.com/a/foto";

	private static final String ACEPTA = "{\"aceptaDocumentos\": true}";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private ClienteAuth clienteAuth;

	@MockitoBean
	private AdministradorCuentas cuentas;

	private UUID id;

	private String correo;

	private List<String> formas;

	private Map<String, Object> metadatos;

	@BeforeEach
	void preparar() {
		id = UUID.randomUUID();
		correo = id + "@ejemplo.com";
		formas = List.of("google");
		metadatos = new HashMap<>(Map.of("full_name", "Ana Pérez", "avatar_url", FOTO));
	}

	private MvcTestResult pedir(HttpMethod metodo, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri(uri)
			.with(jwt().jwt(j -> j.tokenValue("propio")
				.subject(id.toString())
				.claim("email", correo)
				.claim("app_metadata", Map.of("providers", formas))
				.claim("user_metadata", metadatos)))
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult ver(String uri) {
		return pedir(HttpMethod.GET, uri, "");
	}

	private int filas() {
		return jdbc.sql("select count(*) from public.usuarios where id = :id").param("id", id).query(Integer.class).single();
	}

	@Test
	void cp021SinAceptarNoPasaDeLaPantallaNiSeCreaElUsuario() {
		for (String uri : new String[] { "/me", "/me/perfil", "/me/negocios", "/me/datos", "/negocio" }) {
			assertThat(ver(uri)).hasStatus(403)
				.bodyJson()
				.extractingPath("$.detalles[0]")
				.isEqualTo(Consentimientos.FALTA);
		}
		assertThat(pedir(HttpMethod.POST, "/negocios", "{}")).hasStatus(403);
		assertThat(ver("/me/consentimiento")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"email": "%s", "pendiente": true}""".formatted(correo));
		assertThat(pedir(HttpMethod.POST, "/me/consentimiento", "{}")).hasStatus(400);
		assertThat(filas()).isZero();
		assertThat(pedir(HttpMethod.POST, "/auth/salir", "")).hasStatus(204);
	}

	@Test
	void cp021AlAceptarGuardaNombreCorreoYFoto() {
		Instant antes = Instant.now().minusSeconds(1);

		assertThat(pedir(HttpMethod.POST, "/me/consentimiento", ACEPTA)).hasStatus(204);

		verify(clienteAuth).guardarConsentimiento(eq("propio"), any());
		metadatos.put(Consentimientos.CLAVE, Instant.now().toString());
		assertThat(ver("/me")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"nombre": "Ana Pérez", "email": "%s", "foto": "%s"}""".formatted(correo, FOTO));
		assertThat(ver("/me/perfil")).bodyJson().isLenientlyEqualTo("""
				{"foto": "%s", "conGoogle": true, "conContrasena": false}""".formatted(FOTO));
		assertThat(ver("/me/consentimiento")).bodyJson().extractingPath("$.pendiente").isEqualTo(false);
		assertThat(jdbc.sql("select consentimiento_at from public.usuarios where id = :id")
			.param("id", id)
			.query(java.time.OffsetDateTime.class)
			.single()
			.toInstant()).isAfter(antes);
	}

	@Test
	void siSupabaseNoGuardaLaAceptacionNoSeCreaElUsuario() {
		doThrow(new ErrorDeNegocio(503, "x")).when(clienteAuth).guardarConsentimiento(any(), any());

		assertThat(pedir(HttpMethod.POST, "/me/consentimiento", ACEPTA)).hasStatus(503);
		assertThat(filas()).isZero();
	}

	@Test
	void quienYaTeniaCuentaConCorreoEntraALaMismaYSumaLaFoto() {
		usuarios.insertar(id, correo, "Ana", Instant.now());
		formas = List.of("email", "google");

		assertThat(ver("/me/perfil")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"nombre": "Ana", "foto": "%s", "conGoogle": true, "conContrasena": true}""".formatted(FOTO));
	}

	/** Otra persona registró el correo y nunca lo verificó: su aceptación y su nombre no valen. */
	@Test
	void unRegistroSinVerificarNoValeComoAceptacionPropia() {
		usuarios.insertar(id, correo, "Impostor", Instant.parse("2026-01-01T00:00:00Z"));

		assertThat(ver("/me")).hasStatus(403);
		assertThat(pedir(HttpMethod.POST, "/me/consentimiento", ACEPTA)).hasStatus(204);

		metadatos.put(Consentimientos.CLAVE, Instant.now().toString());
		assertThat(ver("/me")).hasStatusOk().bodyJson().extractingPath("$.nombre").isEqualTo("Ana Pérez");
	}

	@Test
	void cancelarBorraLaCuentaRecienCreada() {
		usuarios.insertar(id, correo, "Impostor", Instant.now());

		assertThat(pedir(HttpMethod.DELETE, "/me/consentimiento", "")).hasStatus(204);

		verify(cuentas).eliminar(id);
		assertThat(filas()).isZero();
	}

	@Test
	void cancelarNoBorraUnaCuentaEnUsoAunqueElTokenSeaViejo() {
		usuarios.guardarConConsentimiento(id, correo, "Ana", null, Instant.now());
		when(clienteAuth.tieneConsentimiento("propio")).thenReturn(true);

		assertThat(pedir(HttpMethod.DELETE, "/me/consentimiento", "")).hasStatus(409);
		metadatos.put(Consentimientos.CLAVE, Instant.now().toString());
		assertThat(pedir(HttpMethod.DELETE, "/me/consentimiento", "")).hasStatus(409);

		verify(cuentas, never()).eliminar(any());
		assertThat(filas()).isEqualTo(1);
	}

	@Test
	void siNoSePuedeBorrarEnSupabaseLaFilaSigue() {
		usuarios.insertar(id, correo, "Impostor", Instant.now());
		doThrow(new ErrorDeNegocio(503, "x")).when(cuentas).eliminar(id);

		assertThat(pedir(HttpMethod.DELETE, "/me/consentimiento", "")).hasStatus(503);
		assertThat(filas()).isEqualTo(1);
	}

}
