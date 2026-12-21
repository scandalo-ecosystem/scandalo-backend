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
import ar.com.scandalo.sg.servicio.ServicioRegistro;

/** Llamada a Supabase Auth del registro con correo (SG-1, SG-1.1, SG-1.3). */
class ClienteAuthSupabaseTest {

	private static final String SIGNUP = "https://proyecto.supabase.co/auth/v1/signup"
			+ "?redirect_to=https://scandalo.vercel.app/ingresar?verificada%3D1";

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
					{"email": "ana@ejemplo.com", "password": "Cocina2026", "data": {"nombre": "Ana"}}"""))
			.andRespond(withSuccess("""
					{"id": "%s", "email": "ana@ejemplo.com", "identities": [{"id": "x"}]}""".formatted(id),
					MediaType.APPLICATION_JSON));

		assertThat(cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana")).isEqualTo(id);
		servidor.verify();
	}

	@Test
	void aceptaLaRespuestaConSesion() {
		UUID id = UUID.randomUUID();
		servidor.expect(requestTo(SIGNUP)).andRespond(withSuccess("""
				{"access_token": "t", "user": {"id": "%s", "identities": [{"id": "x"}]}}""".formatted(id),
				MediaType.APPLICATION_JSON));

		assertThat(cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana")).isEqualTo(id);
	}

	@Test
	void usuarioSinIdentidadesEsUnCorreoYaRegistrado() {
		servidor.expect(requestTo(SIGNUP)).andRespond(withSuccess("""
				{"id": "%s", "identities": []}""".formatted(UUID.randomUUID()), MediaType.APPLICATION_JSON));

		assertThatThrownBy(() -> cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(409))
			.hasMessage(ServicioRegistro.CORREO_REGISTRADO);
	}

	@Test
	void errorUserAlreadyExistsEsUnCorreoYaRegistrado() {
		servidor.expect(requestTo(SIGNUP)).andRespond(withStatus(HttpStatus.UNPROCESSABLE_CONTENT)
			.contentType(MediaType.APPLICATION_JSON)
			.body("{\"code\": 422, \"error_code\": \"user_already_exists\"}"));

		assertThatThrownBy(() -> cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana"))
			.hasMessage(ServicioRegistro.CORREO_REGISTRADO);
	}

	@Test
	void limiteDeCorreosDevuelve503() {
		servidor.expect(requestTo(SIGNUP)).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS)
			.body("{\"error_code\": \"over_email_send_rate_limit\"}"));

		assertThatThrownBy(() -> cliente.registrar("ana@ejemplo.com", "Cocina2026", "Ana"))
			.isInstanceOfSatisfying(ErrorDeNegocio.class, e -> assertThat(e.estado()).isEqualTo(503))
			.hasMessage(ClienteAuthSupabase.SERVICIO_NO_DISPONIBLE);
	}

}
