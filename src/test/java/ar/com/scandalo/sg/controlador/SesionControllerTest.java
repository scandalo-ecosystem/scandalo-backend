package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.SeguridadConfig;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios.Usuario;
import ar.com.scandalo.sg.servicio.ClienteAuth.Sesion;
import ar.com.scandalo.sg.servicio.ServicioSesion;
import ar.com.scandalo.sg.servicio.ServicioUsuarios;

/** API de sesión (CU-02, CU-07, SG-3, SG-3.1, SG-3.2, SG-9, CP-01). */
@WebMvcTest(SesionController.class)
@Import(SeguridadConfig.class)
class SesionControllerTest {

	private static final UUID ID = UUID.fromString("6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30");

	private static final Sesion SESION = new Sesion("acceso", "renovar", Instant.parse("2026-12-21T22:20:00Z"), ID);

	private static final String INGRESO = """
			{"email": "ana@ejemplo.com", "contrasena": "Cocina2026"}""";

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ServicioSesion sesiones;

	@MockitoBean
	private ServicioUsuarios usuarios;

	private MockMvcTester.MockMvcRequestBuilder post(String uri, String cuerpo) {
		return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(cuerpo);
	}

	@Test
	void cp0101IngresoDevuelveLosTokens() {
		when(sesiones.ingresar("ana@ejemplo.com", "Cocina2026")).thenReturn(SESION);

		assertThat(post("/auth/ingresar", INGRESO)).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"tokenAcceso": "acceso", "tokenRenovacion": "renovar", "vence": "2026-12-21T22:20:00Z"}""");
	}

	@Test
	void cp0102DatosIncorrectosDevuelve401ConElMensaje() {
		when(sesiones.ingresar(anyString(), anyString()))
			.thenThrow(new ErrorDeNegocio(401, ServicioSesion.CREDENCIALES_INCORRECTAS));

		assertThat(post("/auth/ingresar", INGRESO)).hasStatus(401).bodyJson().isLenientlyEqualTo("""
				{"mensaje": "Correo o contraseña incorrectos."}""");
	}

	@Test
	void cp0104BloqueadoDevuelve423ConLaHora() {
		when(sesiones.ingresar(anyString(), anyString())).thenThrow(new ErrorDeNegocio(423,
				ServicioSesion.INGRESO_BLOQUEADO, List.of("2026-12-21T21:35:00Z")));

		assertThat(post("/auth/ingresar", INGRESO)).hasStatus(423).bodyJson().isLenientlyEqualTo("""
				{"mensaje": "Por seguridad, el ingreso quedó bloqueado por 15 minutos.", "detalles": ["2026-12-21T21:35:00Z"]}""");
	}

	@Test
	void cp0106SinVerificarDevuelve403ConElCodigo() {
		when(sesiones.ingresar(anyString(), anyString())).thenThrow(new ErrorDeNegocio(403,
				ServicioSesion.CUENTA_SIN_VERIFICAR, List.of(ServicioSesion.CODIGO_SIN_VERIFICAR)));

		assertThat(post("/auth/ingresar", INGRESO)).hasStatus(403).bodyJson().isLenientlyEqualTo("""
				{"detalles": ["cuenta_sin_verificar"]}""");
	}

	@Test
	void ingresoSinDatosDevuelve400() {
		assertThat(post("/auth/ingresar", "{\"email\": \"no-es-correo\"}")).hasStatus(400);
		verify(sesiones, never()).ingresar(anyString(), anyString());
	}

	@Test
	void renuevaLaSesion() {
		when(sesiones.renovar("renovar")).thenReturn(SESION);

		assertThat(post("/auth/renovar", "{\"tokenRenovacion\": \"renovar\"}")).hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("{\"tokenAcceso\": \"acceso\"}");
	}

	@Test
	void renovacionVencidaDevuelve401() {
		when(sesiones.renovar("viejo")).thenThrow(new ErrorDeNegocio(401, "La sesión venció. Ingresá de nuevo."));

		assertThat(post("/auth/renovar", "{\"tokenRenovacion\": \"viejo\"}")).hasStatus(401);
	}

	@Test
	void sg32ReenviaLaVerificacionSinSesion() {
		assertThat(post("/auth/reenviar-verificacion", "{\"email\": \"ana@ejemplo.com\"}")).hasStatus(204);
		verify(sesiones).reenviarVerificacion("ana@ejemplo.com");
	}

	@Test
	void sg9SalirRevocaConElTokenDelUsuario() {
		assertThat(mvc.post().uri("/auth/salir").with(jwt().jwt(j -> j.tokenValue("acceso").subject(ID.toString()))))
			.hasStatus(204);
		verify(sesiones).salir("acceso");
	}

	@Test
	void salirSinSesionDevuelve401() {
		assertThat(mvc.post().uri("/auth/salir")).hasStatus(401);
	}

	@Test
	void meDevuelveElUsuarioDelToken() {
		when(usuarios.actual(ID, "ana@ejemplo.com", Map.of("nombre", "Ana")))
			.thenReturn(new Usuario(ID, "ana@ejemplo.com", "Ana", null));

		assertThat(mvc.get()
			.uri("/me")
			.with(jwt().jwt(j -> j.subject(ID.toString())
				.claim("email", "ana@ejemplo.com")
				.claim("user_metadata", Map.of("nombre", "Ana"))))).hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"id": "6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30", "email": "ana@ejemplo.com", "nombre": "Ana"}""");
	}

	@Test
	void meSinTokenDevuelve401() {
		assertThat(mvc.get().uri("/me")).hasStatus(401);
	}

	@Test
	void serviciosCaidosDevuelven503() {
		doThrow(new ErrorDeNegocio(503, "No pudimos iniciar la sesión. Intentá nuevamente en unos minutos."))
			.when(sesiones)
			.reenviarVerificacion(anyString());

		assertThat(post("/auth/reenviar-verificacion", "{\"email\": \"ana@ejemplo.com\"}")).hasStatus(503);
	}

}
