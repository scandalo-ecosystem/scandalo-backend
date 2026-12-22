package ar.com.scandalo.comun.dominio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** CUIT con dígito verificador (SG-2). */
class CuitTest {

	@ParameterizedTest
	@ValueSource(strings = { "30-71234567-1", "30712345671", " 30 71234567 1 ", "20-12345678-6", "30-50001091-2" })
	void validos(String cuit) {
		assertThat(Cuit.esValido(cuit)).isTrue();
	}

	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "30-71234567-9", "30-71234567-8", "3071234567", "307123456711", "30.71234567.1", "",
			"abc" })
	void invalidos(String cuit) {
		assertThat(Cuit.esValido(cuit)).isFalse();
	}

	@Test
	void restoDiezNoTieneDigitoPosible() {
		// 20-00000001: la suma da resto 1 y el dígito sería 10, así que ningún verificador sirve
		for (int d = 0; d <= 9; d++) {
			assertThat(Cuit.esValido("2000000001" + d)).isFalse();
		}
	}

	@Test
	void restoOnceDaCero() {
		// 20-00000006: la suma da 22, resto 0, y el dígito es 0
		assertThat(Cuit.esValido("20-00000006-0")).isTrue();
	}

	@Test
	void normalizaConGuiones() {
		assertThat(new Cuit("30712345671").valor()).isEqualTo("30-71234567-1");
	}

	@Test
	void rechazaUnoInvalido() {
		assertThatThrownBy(() -> new Cuit("30-71234567-9")).isInstanceOf(IllegalArgumentException.class);
	}

}
