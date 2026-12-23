package ar.com.scandalo.comun.correo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

import java.io.IOException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ar.com.scandalo.comun.correo.CanalCorreo.Correo;
import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;

/** Envío por la API de Brevo (AN-3). */
class CorreoBrevoTest {

	private static final Correo CORREO = new Correo("ana@ejemplo.com", "Ana", "Hola", "<p>Hola</p>", "Hola", "k1");

	private final RestClient.Builder builder = RestClient.builder();

	private final MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();

	private final CorreoBrevo brevo = new CorreoBrevo(builder, " clave ", "avisos@ejemplo.com");

	@Test
	void mandaElCorreo() {
		servidor.expect(requestTo("https://api.brevo.com/v3/smtp/email"))
			.andExpect(method(HttpMethod.POST))
			.andExpect(header("api-key", "clave"))
			.andExpect(content().json("""
					{"sender": {"name": "Scandalo", "email": "avisos@ejemplo.com"},
					 "to": [{"name": "Ana", "email": "ana@ejemplo.com"}], "subject": "Hola",
					 "htmlContent": "<p>Hola</p>", "textContent": "Hola", "headers": {"IdempotencyKey": "k1"}}"""))
			.andRespond(withStatus(HttpStatus.CREATED));
		brevo.enviar(CORREO);
		servidor.verify();
	}

	@ParameterizedTest
	@CsvSource({ "400, false", "401, true", "429, true", "503, true" })
	void unRechazoNoMuestraLaDireccion(int estado, boolean general) {
		servidor.expect(requestTo(CorreoBrevo.URL))
			.andRespond(withStatus(HttpStatus.valueOf(estado)).body("{\"message\": \"ana@ejemplo.com\"}"));
		assertThatExceptionOfType(CorreoNoEnviado.class).isThrownBy(() -> brevo.enviar(CORREO))
			.withMessage("Brevo respondió " + estado)
			.matches(e -> e.general() == general);
	}

	@Test
	void respondenAQuienLoMando() {
		servidor.expect(requestTo(CorreoBrevo.URL))
			.andExpect(content().json("{\"replyTo\": {\"email\": \"ana@resto.com\"}}"))
			.andRespond(withStatus(HttpStatus.CREATED));
		brevo.enviar(new Correo("sur@ejemplo.com", "Sur", "Pedido", "h", "t", "k2", "ana@resto.com"));
		servidor.verify();
	}

	@Test
	void unaRepeticionYaHabiaSalido() {
		servidor.expect(requestTo(CorreoBrevo.URL))
			.andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"code\": \"duplicate_parameter\"}"));
		brevo.enviar(CORREO);
		servidor.verify();
	}

	@Test
	void siNoContestaFallaParaTodos() {
		servidor.expect(requestTo(CorreoBrevo.URL)).andRespond(withException(new IOException("x")));
		assertThatExceptionOfType(CorreoNoEnviado.class).isThrownBy(() -> brevo.enviar(CORREO))
			.matches(CorreoNoEnviado::general);
	}

	@Test
	void sinClaveORemitenteEstaApagado() {
		assertThat(brevo.configurado()).isTrue();
		assertThat(new CorreoBrevo(builder, "", "a@b.com").configurado()).isFalse();
		assertThat(new CorreoBrevo(builder, "clave", " ").configurado()).isFalse();
	}

}
