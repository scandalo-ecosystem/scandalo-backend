package ar.com.scandalo.id.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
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
	void id5LasTresMayoresYElRestoEnOtros() {
		GastoDelMes g = GastoDelMes.de(Map.of(Categoria.DESPENSA, m("600"), Categoria.LACTEOS, m("200"),
				Categoria.CARNES, m("100"), Categoria.ACEITES, m("60"), Categoria.BEBIDAS, m("40")));
		assertThat(g.total()).isEqualByComparingTo("1000");
		assertThat(g.partes()).containsExactly(new Parte(Categoria.DESPENSA, m("600"), 60),
				new Parte(Categoria.LACTEOS, m("200"), 20), new Parte(Categoria.CARNES, m("100"), 10),
				new Parte(Categoria.OTROS, m("100"), 10));
	}

	@Test
	void id5LaCategoriaOtrosVaAlFinalAunqueSeaLaMayor() {
		assertThat(GastoDelMes.de(Map.of(Categoria.OTROS, m("90"), Categoria.HUEVOS, m("10"))).partes())
			.containsExactly(new Parte(Categoria.HUEVOS, m("10"), 10), new Parte(Categoria.OTROS, m("90"), 90));
	}

	@Test
	void id5LosPorcentajesSuman100YLosEmpatesTienenOrdenFijo() {
		assertThat(GastoDelMes
			.de(Map.of(Categoria.CARNES, m("0.01"), Categoria.LACTEOS, m("0.01"), Categoria.VERDURAS, m("0.01")))
			.partes()).extracting(Parte::categoria, Parte::porcentaje)
			.containsExactly(org.assertj.core.groups.Tuple.tuple(Categoria.CARNES, 34),
					org.assertj.core.groups.Tuple.tuple(Categoria.LACTEOS, 33),
					org.assertj.core.groups.Tuple.tuple(Categoria.VERDURAS, 33));
	}

	@Test
	void id5MesSinCompras() {
		GastoDelMes g = GastoDelMes.de(Map.of());
		assertThat(g.total()).isZero();
		assertThat(g.partes()).isEmpty();
	}

}
