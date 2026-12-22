package ar.com.scandalo.in.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ar.com.scandalo.in.dominio.ResumenVariaciones.Parte;

/** IN-3. Variación de precios y resumen. */
class VariacionTest {

	@ParameterizedTest
	@CsvSource({ "980, 1050, 7.1", "1000, 1200, 20.0", "2000, 1938, -3.1", "500, 500, 0.0", "10000, 10004, 0.0",
			"1000, 1000.5, 0.1", "1000, 999.5, -0.1", "0.01, 999999999999.99, 9999999999999800.0" })
	void in3PorcentajeConUnDecimal(BigDecimal anterior, BigDecimal actual, BigDecimal esperado) {
		assertThat(Variacion.entre(anterior, actual)).isEqualTo(esperado);
	}

	@Test
	void in3SinPrecioConQueCompararNoHayVariacion() {
		assertThat(Variacion.entre(null, BigDecimal.TEN)).isNull();
		assertThat(Variacion.entre(BigDecimal.TEN, null)).isNull();
		assertThat(Variacion.entre(BigDecimal.ZERO, BigDecimal.TEN)).isNull();
	}

	/** Insumos con precio 100 y el actual indicado; null = sin actualizar. */
	private static ResumenVariaciones resumen(String... actuales) {
		List<Comparacion> l = new ArrayList<>();
		for (String a : actuales) {
			l.add(new Comparacion(UUID.randomUUID(), "x", Categoria.OTROS, new BigDecimal("100"),
					a == null ? null : new BigDecimal(a)));
		}
		return ResumenVariaciones.de(l);
	}

	@Test
	void in3CuentaYRepartePorcentajesQueSuman100() {
		// 37,5 + 25 + 25 + 12,5: el punto que falta va al primero de los dos restos iguales.
		assertThat(resumen("110", "120", "130", "90", "80", "100", "100", null)).isEqualTo(new ResumenVariaciones(
				new Parte(3, 38), new Parte(2, 25), new Parte(2, 25), new Parte(1, 12), 8));
		assertThat(resumen("110", "90", "100")).isEqualTo(
				new ResumenVariaciones(new Parte(1, 34), new Parte(1, 33), new Parte(1, 33), new Parte(0, 0), 3));
	}

	@Test
	void in3ResumenSinInsumos() {
		Parte nada = new Parte(0, 0);
		assertThat(resumen()).isEqualTo(new ResumenVariaciones(nada, nada, nada, nada, 0));
	}

}
