package ar.com.scandalo.pp.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** PP-1. Formas de escribir un teléfono argentino. */
class TelefonoTest {

	@ParameterizedTest
	@CsvSource({ "11 5555-1234, +54 11 5555-1234", "011 15 5555-1234, +54 11 5555-1234",
			"+54 9 11 5555-1234, +54 11 5555-1234", "+5491155551234, +54 11 5555-1234",
			"1155551234, +54 11 5555-1234", "111555551234, +54 11 5555-1234", "0054 11 5555 1234, +54 11 5555-1234",
			"(011) 5555-1234, +54 11 5555-1234", "3489 55-0101, +54 3489 55-0101",
			"03489 15 55-0101, +54 3489 55-0101", "(0341) 15-555-1234, +54 341 555-1234",
			"341 555-1234, +54 341 555-1234", "3415551234, +54 3415551234", "0341155551234, +54 341 555-1234",
			"+54 11 5555-1234, +54 11 5555-1234", "+54 3415551234, +54 3415551234" })
	void pp1Normaliza(String texto, String esperado) {
		assertThat(Telefono.normalizar(texto)).contains(esperado);
	}

	@ParameterizedTest
	@ValueSource(strings = { "5555-1234", "15 5555-1234", "11 5555-123", "11 5555-12345", "+598 99 123 456",
			"llamar al 11 5555-1234", "-", "34115155551", "341999551234", "111234567890123" })
	void pp1Rechaza(String texto) {
		assertThat(Telefono.normalizar(texto)).isEmpty();
	}

}
