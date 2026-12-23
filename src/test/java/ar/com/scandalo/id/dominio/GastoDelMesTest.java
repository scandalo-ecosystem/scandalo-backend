package ar.com.scandalo.id.dominio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.id.dominio.GastoDelMes.Parte;
import ar.com.scandalo.in.dominio.Categoria;

/** Reparto del gasto del mes (CU-12, ID-5). */
class GastoDelMesTest {

	private static BigDecimal m(String monto) {
		return new BigDecimal(monto);
	}

	@Test
	void id5ElTotalEsLoFacturadoYElIvaVaAparte() {
		GastoDelMes g = GastoDelMes.de(m("545233.18"),
				Map.of(Categoria.CARNES, m("156360"), Categoria.DESPENSA, m("105860"), Categoria.LACTEOS, m("96335"),
						Categoria.VERDURAS, m("50185"), Categoria.ACEITES, m("31600"), Categoria.HUEVOS, m("27200")));
		assertThat(g.total()).isEqualByComparingTo("545233.18");
		assertThat(g.partes()).extracting(Parte::categoria, Parte::porcentaje)
			.containsExactly(tuple(Categoria.CARNES, 29), tuple(Categoria.DESPENSA, 19), tuple(Categoria.LACTEOS, 18),
					tuple(Categoria.VERDURAS, 9), tuple(Categoria.ACEITES, 6), tuple(Categoria.HUEVOS, 5));
		assertThat(g.otrosConceptos()).isEqualByComparingTo("77693.18");
		assertThat(g.porcentajeOtrosConceptos()).isEqualTo(14);
	}

	@Test
	void id5LasSeisMayoresYElRestoEnOtros() {
		Map<String, BigDecimal> gastos = new HashMap<>(Map.of(Categoria.DESPENSA, m("300"), Categoria.LACTEOS,
				m("200"), Categoria.CARNES, m("150"), Categoria.ACEITES, m("120"), "Frutos secos", m("100"),
				Categoria.BEBIDAS, m("80"), Categoria.HUEVOS, m("30"), Categoria.OTROS, m("20")));
		GastoDelMes g = GastoDelMes.de(m("1000"), gastos);
		assertThat(g.partes()).extracting(Parte::categoria, Parte::porcentaje)
			.containsExactly(tuple(Categoria.DESPENSA, 30), tuple(Categoria.LACTEOS, 20), tuple(Categoria.CARNES, 15),
					tuple(Categoria.ACEITES, 12), tuple("Frutos secos", 10), tuple(Categoria.BEBIDAS, 8),
					tuple(Categoria.OTROS, 5));
		assertThat(g.otrosConceptos()).isZero();
	}

	@Test
	void id5LaCategoriaOtrosVaAlFinalAunqueSeaLaMayor() {
		assertThat(
				GastoDelMes.de(m("100"), Map.of(Categoria.OTROS, m("90"), Categoria.HUEVOS, m("10"))).partes())
			.containsExactly(new Parte(Categoria.HUEVOS, m("10"), 10), new Parte(Categoria.OTROS, m("90"), 90));
	}

	@Test
	void id5LosPorcentajesSuman100YLosEmpatesTienenOrdenFijo() {
		assertThat(GastoDelMes
			.de(m("0.03"),
					Map.of(Categoria.CARNES, m("0.01"), Categoria.LACTEOS, m("0.01"), Categoria.VERDURAS, m("0.01")))
			.partes()).extracting(Parte::categoria, Parte::porcentaje)
			.containsExactly(tuple(Categoria.CARNES, 34), tuple(Categoria.LACTEOS, 33), tuple(Categoria.VERDURAS, 33));
	}

	@Test
	void id5ConDescuentoLosPorcentajesSonSobreLosItems() {
		GastoDelMes g = GastoDelMes.de(m("90"), Map.of(Categoria.CARNES, m("75"), Categoria.HUEVOS, m("25")));
		assertThat(g.total()).isEqualByComparingTo("90");
		assertThat(g.partes()).extracting(Parte::porcentaje).containsExactly(75, 25);
		assertThat(g.otrosConceptos()).isEqualByComparingTo("-10");
		assertThat(g.porcentajeOtrosConceptos()).isZero();
	}

	@Test
	void id5MesSinCompras() {
		GastoDelMes g = GastoDelMes.de(BigDecimal.ZERO, Map.of());
		assertThat(g.total()).isZero();
		assertThat(g.partes()).isEmpty();
	}

}
