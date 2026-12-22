package ar.com.scandalo.comun.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** RNF-11. Precisión de montos y cantidades. */
class DecimalesTest {

	@ParameterizedTest
	@CsvSource({ "6330, 6330.00", "1.005, 1.01", "1.004, 1.00", "999999999999.99, 999999999999.99" })
	void rnf11MontoConDosDecimales(BigDecimal valor, BigDecimal esperado) {
		assertThat(Decimales.monto(valor)).contains(esperado);
	}

	@ParameterizedTest
	@ValueSource(strings = { "1000000000000", "999999999999.995", "1e999999999", "1e-999999999" })
	void rnf11MontoQueNoEntra(BigDecimal valor) {
		assertThat(Decimales.monto(valor)).isEmpty();
	}

	@ParameterizedTest
	@CsvSource({ "0.2505, 0.251", "999999999.999, 999999999.999" })
	void rnf11CantidadConTresDecimales(BigDecimal valor, BigDecimal esperado) {
		assertThat(Decimales.cantidad(valor)).contains(esperado);
	}

}
