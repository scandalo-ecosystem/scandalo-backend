package ar.com.scandalo.pc.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ar.com.scandalo.pc.dominio.Margen.Nivel;

/** CP-08.3, CP-08.4 y los cortes del color. Margen real y food cost (PC-3, PC-5). */
class MargenTest {

	private static final BigDecimal OBJETIVO = new BigDecimal("65.00");

	private static Margen margen(String costo, String precio) {
		return Margen.de(new BigDecimal(costo), new BigDecimal(precio), OBJETIVO);
	}

	@ParameterizedTest
	@CsvSource({ "3820, 12500, 69.44, 30.56", "3820, 13500, 71.70, 28.30", "1000, 800, -25.00, 125.00",
			"0.004, 100, 100.00, 0.00" })
	void cp083y4MargenRealYFoodCost(String costo, String precio, String real, String foodCost) {
		Margen m = margen(costo, precio);

		assertThat(m.real()).isEqualTo(real);
		assertThat(m.foodCost()).isEqualTo(foodCost);
	}

	@ParameterizedTest
	@CsvSource({ "3500, EN_RANGO", "3501, BAJO", "4500, BAJO", "4501, CRITICO", "12000, CRITICO",
			// 64,996% se guarda y se compara como 65,00%.
			"3500.4, EN_RANGO" })
	void pc5CortesDelColor(String costo, Nivel nivel) {
		assertThat(margen(costo, "10000").nivel()).isEqualTo(nivel);
	}

	@Test
	void pc3SinCostoOSinPrecioNoHayMargen() {
		assertThat(Margen.de(null, BigDecimal.TEN, OBJETIVO)).isNull();
		assertThat(Margen.de(BigDecimal.TEN, null, OBJETIVO)).isNull();
		assertThat(Margen.de(BigDecimal.TEN, BigDecimal.ZERO, OBJETIVO)).isNull();
		assertThat(Margen.de(BigDecimal.ONE, BigDecimal.TEN, null).nivel()).isNull();
	}

}
