package ar.com.scandalo.sg.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Planillas para Excel en español (SG-7). */
class CsvTest {

	@Test
	void separaConPuntoYComaYUsaComaDecimal() {
		assertThat(Csv.de(List.of("Insumo", "Precio", "Stock", "Porciones"),
				List.of(Arrays.asList("Ñoquis", new BigDecimal("1850.50"), null, 4))))
			.isEqualTo("\uFEFFInsumo;Precio;Stock;Porciones\r\nÑoquis;1850,50;;4\r\n");
	}

	@ParameterizedTest
	@CsvSource(quoteCharacter = '`', value = { "=1+1, '=1+1", "+54911, '+54911", "-5, '-5", "@SUM(A1), '@SUM(A1)",
			"a;b, `\"a;b\"`", "9\" x 2, `\"9\"\" x 2\"`", "=A1;B1, `\"'=A1;B1\"`", "Tomate, Tomate" })
	void ningunTextoSeEjecutaNiRompeLaFila(String texto, String esperado) {
		assertThat(Csv.celda(texto)).isEqualTo(esperado);
	}

	@Test
	void unNumeroNegativoSigueSiendoNumero() {
		assertThat(Csv.celda(new BigDecimal("-2.500"))).isEqualTo("-2,500");
		assertThat(Csv.celda("dos\nlíneas")).isEqualTo("\"dos\nlíneas\"");
		assertThat(Csv.celda("")).isEmpty();
	}

}
