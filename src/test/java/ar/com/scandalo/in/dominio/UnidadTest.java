package ar.com.scandalo.in.dominio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** IN-7. Conversión de unidades. */
class UnidadTest {

	@ParameterizedTest
	@CsvSource({ "250, G, KG, 0.250", "0.250, KG, G, 250", "1.5, L, ML, 1500", "1500, ML, L, 1.5", "3, KG, KG, 3",
			"12, UNIDAD, UNIDAD, 12", "0.001, G, KG, 0.000001" })
	void in7ConvierteCantidades(BigDecimal cantidad, Unidad de, Unidad a, BigDecimal esperado) {
		assertThat(de.convertir(cantidad, a)).isEqualByComparingTo(esperado);
	}

	@ParameterizedTest
	@CsvSource({ "8400, KG, G, 8.40", "8.40, G, KG, 8400", "1234.56, L, ML, 1.23456", "210, UNIDAD, UNIDAD, 210" })
	void in7ConviertePreciosSinRedondear(BigDecimal precio, Unidad de, Unidad a, BigDecimal esperado) {
		assertThat(de.convertirPrecio(precio, a)).isEqualByComparingTo(esperado);
	}

	@ParameterizedTest
	@CsvSource({ "KG, L", "KG, UNIDAD", "ML, G", "UNIDAD, L" })
	void in7RechazaUnidadesIncompatibles(Unidad de, Unidad a) {
		assertThat(de.esCompatible(a)).isFalse();
		assertThatIllegalArgumentException().isThrownBy(() -> de.convertir(BigDecimal.ONE, a));
		assertThatIllegalArgumentException().isThrownBy(() -> de.convertirPrecio(BigDecimal.ONE, a));
	}

	@Test
	void in7ElCostoEsElMismoEnCualquieraDeLasDosUnidades() {
		BigDecimal porKilo = new BigDecimal("1234.56").multiply(Unidad.G.convertir(new BigDecimal("250"), Unidad.KG));
		BigDecimal porGramo = Unidad.KG.convertirPrecio(new BigDecimal("1234.56"), Unidad.G)
			.multiply(new BigDecimal("250"));
		assertThat(porGramo).isEqualByComparingTo(porKilo);
	}

}
