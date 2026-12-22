package ar.com.scandalo.id.repositorio;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

/** Despertar al servicio OCR (CU-09, Arquitectura 4.2). */
class LectorOcrWebTest {

	private final RestClient.Builder builder = RestClient.builder();

	private final MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();

	@Test
	void pideElEstadoSinEsperar() {
		servidor.expect(requestTo("https://ocr.ejemplo/estado")).andRespond(withSuccess());
		new LectorOcrWeb(builder, " https://ocr.ejemplo/ ").despertar();
		servidor.verify(Duration.ofSeconds(5));
	}

	@Test
	void siNoContestaNoFalla() {
		servidor.expect(requestTo("https://ocr.ejemplo/estado")).andRespond(withServerError());
		assertThatCode(() -> new LectorOcrWeb(builder, "https://ocr.ejemplo").llamar()).doesNotThrowAnyException();
	}

	@Test
	void sinDireccionNoHaceNada() {
		new LectorOcrWeb(builder, "").despertar();
		servidor.verify();
	}

}
