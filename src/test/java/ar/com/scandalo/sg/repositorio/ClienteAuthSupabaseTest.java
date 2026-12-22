package ar.com.scandalo.sg.repositorio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.sg.servicio.ServicioRecuperacion;
import ar.com.scandalo.sg.servicio.ServicioRegistro;

/** Llamada a Supabase Auth del registro con correo (SG-1, SG-1.1, SG-1.3). */
class ClienteAuthSupabaseTest {

	private static final String SIGNUP = "https://proyecto.supabase.co/auth/v1/signup"
			+ "?redirect_to=https://scandalo.vercel.app/ingresar?verificada%3D1";

	private static final java.time.Instant CONSENTIMIENTO = java.time.Instant.parse("2026-12-21T15:00:00Z");

	private static final String BASE = "https://proyecto.supabase.co/auth/v1";

	private MockRestServiceServer servidor;

	private ClienteAuthSupabase cliente;

	@BeforeEach
	void preparar() {
		RestClient.Builder builder = RestClient.builder();
		servidor = MockRestServiceServer.bindTo(builder).build();
		cliente = new ClienteAuthSupabase(builder, "https://proyecto.supabase.co/", "clave-publicable",
				"https://scandalo.vercel.app/");
	}

	@Test
	void enviaCorreoContrasenaNombreYDestinoDelEnlace() {
		UUID id = UUID.randomUUID();
		servidor.expect(requestTo(SIGNUP))
			.andExpect(method(HttpMethod.POST))
			.andExpect(header("apikey", "clave-publicable"))
			.andExpect(content().json("""
					{"email": "ana@ejemplo.com", "password": "Cocina2026", "data": {"nombre": "Ana", "consentimiento_at": "2026-12-21T15:00:00Z"}}"""))
			.andRespond(withSuccess("""
					{"id": "%s", "email": "ana@ejemplo.com", "identities": [{"id": "x"}]}""".formatted(id),
					MediaType.APPLICATION_JSON));

		assertThat(cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana", CONSENTIMIENTO)).isEqualTo(id);
		servidor.verify();
	}

	@Test
	void aceptaLaRespuestaConSesion() {
		UUID id = UUID.randomUUID();
		servidor.expect(requestTo(SIGNUP)).andRespond(withSuccess("""
				{"access_token": "t", "user": {"id": "%s", "identities": [{"id": "x"}]}}""".formatted(id),
				MediaType.APPLICATION_JSON));

		assertThat(cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana", CONSENTIMIENTO)).isEqualTo(id);
	}

	@Test
	void usuarioSinIdentidadesEsUnCorreoYaRegistrado() {
		servidor.expect(requestTo(SIGNUP)).andRespond(withSuccess("""
				{"id": "%s", "identities": []}""".formatted(UUID.randomUUID()), MediaType.APPLICATION_JSON));

		assertThatThrownBy(() -> cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana", CONSENTIMIENTO))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(409))
			.hasMessage(ServicioRegistro.CORREO_REGISTRADO);
	}

	@Test
	void errorUserAlreadyExistsEsUnCorreoYaRegistrado() {
		servidor.expect(requestTo(SIGNUP)).andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.contentType(MediaType.APPLICATION_JSON)
			.body("{\"code\": 422, \"error_code\": \"user_already_exists\"}"));

		assertThatThrownBy(() -> cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana", CONSENTIMIENTO))
			.hasMessage(ServicioRegistro.CORREO_REGISTRADO);
	}

	@Test
	void limiteDeCorreosDevuelve503() {
		servidor.expect(requestTo(SIGNUP)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
			.body("{\"error_code\": \"over_email_send_rate_limit\"}"));

		assertThatThrownBy(() -> cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana", CONSENTIMIENTO))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(503))
			.hasMessage(ClienteAuthSupabase.SERVICIO_NO_DISPONIBLE);
	}

	// ---------- Ingreso, renovación, reenvío y salida (SG-3, SG-3.2, SG-9) ----------

	private static final String SESION = """
			{"access_token": "acceso", "refresh_token": "renovar", "expires_in": 3600, "expires_at": 1798000000,
			 "user": {"id": "6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30"}}""";

	@Test
	void ingresoCorrectoDevuelveLaSesion() {
		servidor.expect(requestTo(BASE + "/token?grant_type=password"))
			.andExpect(header("apikey", "clave-publicable"))
			.andExpect(content().json("""
					{"email": "ana@ejemplo.com", "password": "Cocina2026"}"""))
			.andRespond(withSuccess(SESION, MediaType.APPLICATION_JSON));

		var ingreso = cliente.ingresar("ana@ejemplo.com", "Cocina2026");

		assertThat(ingreso.resultado()).isEqualTo(ar.com.scandalo.sg.servicio.ClienteAuth.Resultado.CORRECTO);
		assertThat(ingreso.sesion().tokenAcceso()).isEqualTo("acceso");
		assertThat(ingreso.sesion().tokenRenovacion()).isEqualTo("renovar");
		assertThat(ingreso.sesion().vence()).isEqualTo(java.time.Instant.ofEpochSecond(1798000000));
		assertThat(ingreso.sesion().usuarioId()).isEqualTo(UUID.fromString("6f1c2b0e-1d2a-4c55-9a77-0b6a9c1e2f30"));
	}

	@Test
	void credencialesInvalidas() {
		servidor.expect(requestTo(BASE + "/token?grant_type=password"))
			.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
				.body("{\"code\": 400, \"error_code\": \"invalid_credentials\"}"));

		assertThat(cliente.ingresar("ana@ejemplo.com", "mal").resultado())
			.isEqualTo(ar.com.scandalo.sg.servicio.ClienteAuth.Resultado.CREDENCIALES_INVALIDAS);
	}

	@Test
	void cuentaSinVerificar() {
		servidor.expect(requestTo(BASE + "/token?grant_type=password"))
			.andRespond(withStatus(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON)
				.body("{\"code\": 400, \"error_code\": \"email_not_confirmed\"}"));

		assertThat(cliente.ingresar("ana@ejemplo.com", "Cocina2026").resultado())
			.isEqualTo(ar.com.scandalo.sg.servicio.ClienteAuth.Resultado.SIN_VERIFICAR);
	}

	@Test
	void otroErrorDelIngresoDevuelve503() {
		servidor.expect(requestTo(BASE + "/token?grant_type=password"))
			.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body("{\"error_code\": \"over_request_rate_limit\"}"));

		assertThatThrownBy(() -> cliente.ingresar("ana@ejemplo.com", "Cocina2026"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(503));
	}

	@Test
	void renuevaLaSesion() {
		servidor.expect(requestTo(BASE + "/token?grant_type=refresh_token"))
			.andExpect(content().json("{\"refresh_token\": \"renovar\"}"))
			.andRespond(withSuccess(SESION, MediaType.APPLICATION_JSON));

		assertThat(cliente.renovar("renovar").tokenAcceso()).isEqualTo("acceso");
	}

	@Test
	void tokenDeRenovacionRevocadoDevuelve401() {
		servidor.expect(requestTo(BASE + "/token?grant_type=refresh_token"))
			.andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"error_code\": \"refresh_token_not_found\"}"));

		assertThatThrownBy(() -> cliente.renovar("viejo"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(401));
	}

	@Test
	void reenviaElCorreoDeVerificacion() {
		servidor.expect(requestTo(BASE + "/resend?redirect_to=https://scandalo.vercel.app/ingresar?verificada%3D1"))
			.andExpect(content().json("{\"type\": \"signup\", \"email\": \"ana@ejemplo.com\"}"))
			.andRespond(withSuccess());

		cliente.reenviarVerificacion("ana@ejemplo.com");
		servidor.verify();
	}

	@Test
	void reenvioRechazadoDevuelve503() {
		servidor.expect(requestTo(BASE + "/resend?redirect_to=https://scandalo.vercel.app/ingresar?verificada%3D1"))
			.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

		assertThatThrownBy(() -> cliente.reenviarVerificacion("ana@ejemplo.com"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(503));
	}

	@Test
	void salirRevocaLaSesionDelDispositivo() {
		servidor.expect(requestTo(BASE + "/logout?scope=local"))
			.andExpect(header("Authorization", "Bearer acceso"))
			.andRespond(withSuccess());

		cliente.salir("acceso");
		servidor.verify();
	}

	@Test
	void salirConTokenVencidoNoFalla() {
		servidor.expect(requestTo(BASE + "/logout?scope=local")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

		cliente.salir("vencido");
		servidor.verify();
	}

	@Test
	void sg4PideElCorreoDeRecuperacionConElDestino() {
		servidor.expect(requestTo(BASE + "/recover?redirect_to=https://scandalo.vercel.app/nueva-contrasena"))
			.andExpect(method(HttpMethod.POST))
			.andExpect(content().json("""
					{"email": "ana@ejemplo.com"}"""))
			.andRespond(withSuccess());

		cliente.recuperar("ana@ejemplo.com");
		servidor.verify();
	}

	@Test
	void sg4RecuperacionRechazadaEs503() {
		servidor.expect(requestTo(BASE + "/recover?redirect_to=https://scandalo.vercel.app/nueva-contrasena"))
			.andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS));

		assertThatThrownBy(() -> cliente.recuperar("ana@ejemplo.com")).isInstanceOf(ErrorDeNegocio.class);
	}

	@Test
	void sg4CambiaLaContrasenaConElTokenDelEnlace() {
		servidor.expect(requestTo(BASE + "/user"))
			.andExpect(method(HttpMethod.PUT))
			.andExpect(header("Authorization", "Bearer token-recuperacion"))
			.andExpect(content().json("""
					{"password": "Cocina2027"}"""))
			.andRespond(withSuccess("""
					{"id": "x", "email": "ana@ejemplo.com"}""", MediaType.APPLICATION_JSON));

		assertThat(cliente.cambiarContrasena("token-recuperacion", "Cocina2027")).isEqualTo("ana@ejemplo.com");
	}

	@Test
	void sg4TokenVencidoEs401ConElMensaje() {
		servidor.expect(requestTo(BASE + "/user")).andRespond(withStatus(HttpStatus.UNAUTHORIZED)
			.body("{\"error_code\":\"bad_jwt\"}").contentType(MediaType.APPLICATION_JSON));

		assertThatThrownBy(() -> cliente.cambiarContrasena("viejo", "Cocina2027"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(401))
			.hasMessage(ServicioRecuperacion.ENLACE_VENCIDO);
	}

	@Test
	void sg4MismaContrasenaEs400() {
		servidor.expect(requestTo(BASE + "/user")).andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.body("{\"error_code\":\"same_password\"}").contentType(MediaType.APPLICATION_JSON));

		assertThatThrownBy(() -> cliente.cambiarContrasena("token", "Cocina2026"))
			.hasMessage(ServicioRecuperacion.CONTRASENA_REPETIDA);
	}

	@Test
	void sg4ErrorDelServidorEs503() {
		servidor.expect(requestTo(BASE + "/user")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

		assertThatThrownBy(() -> cliente.cambiarContrasena("token", "Cocina2027"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(503));
	}

	@Test
	void sg1GuardaElConsentimientoEnLaCuenta() {
		servidor.expect(requestTo(BASE + "/user"))
			.andExpect(method(HttpMethod.PUT))
			.andExpect(header("Authorization", "Bearer propio"))
			.andExpect(content().json("""
					{"data": {"consentimiento_at": "2026-12-22T12:00:00Z"}}"""))
			.andRespond(withSuccess("{}", MediaType.APPLICATION_JSON));

		cliente.guardarConsentimiento("propio", java.time.Instant.parse("2026-12-22T12:00:00Z"));
		servidor.verify();
	}

	@Test
	void sg1ConsultaElConsentimientoEnLaCuenta() {
		servidor.expect(requestTo(BASE + "/user"))
			.andExpect(method(HttpMethod.GET))
			.andRespond(withSuccess("""
					{"user_metadata": {"consentimiento_at": "2026-12-22T12:00:00Z"}}""", MediaType.APPLICATION_JSON));
		servidor.expect(requestTo(BASE + "/user"))
			.andRespond(withSuccess("""
					{"user_metadata": {}}""", MediaType.APPLICATION_JSON));

		assertThat(cliente.tieneConsentimiento("propio")).isTrue();
		assertThat(cliente.tieneConsentimiento("propio")).isFalse();
	}

	@Test
	void sg1SinRespuestaDeSupabaseNoSeDaPorAceptado() {
		servidor.expect(requestTo(BASE + "/user")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));
		servidor.expect(requestTo(BASE + "/user")).andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR));

		assertThatThrownBy(() -> cliente.tieneConsentimiento("viejo"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(401));
		assertThatThrownBy(() -> cliente.tieneConsentimiento("propio"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(503));
	}

}
