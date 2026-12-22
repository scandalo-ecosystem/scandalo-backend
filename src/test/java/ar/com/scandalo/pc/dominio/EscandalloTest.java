package ar.com.scandalo.pc.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ar.com.scandalo.in.dominio.Unidad;

/** CP-08. Cálculo del costo y del precio (PC-3, IN-7, RNF-11). */
class EscandalloTest {

	private static BigDecimal n(String valor) {
		return valor == null ? null : new BigDecimal(valor);
	}

	private static ItemReceta item(String cantidad, Unidad unidad, String merma, String precio, Unidad unidadInsumo) {
		return new ItemReceta(new InsumoUsado(UUID.randomUUID(), "Insumo", unidadInsumo, n(precio)), n(cantidad),
				unidad, n(merma));
	}

	private static ItemReceta item(String cantidad, Unidad unidad, String precio) {
		return item(cantidad, unidad, "0", precio, unidad);
	}

	/** Los nueve ingredientes de la pantalla 10. */
	private static List<ItemReceta> milanesa() {
		return List.of(item("0.200", Unidad.KG, "8400"), item("0.080", Unidad.KG, "6330"),
				item("0.250", Unidad.KG, "1600"), item("0.040", Unidad.KG, "9500"), item("0.080", Unidad.L, "4120"),
				item("1", Unidad.UNIDAD, "210"), item("0.050", Unidad.KG, "2400"), item("0.060", Unidad.KG, "1850"),
				item("0.010", Unidad.KG, "8300"));
	}

	private static Escandallo escandallo(int porciones, String margen, List<ItemReceta> items) {
		return new Escandallo(porciones, n(margen), items);
	}

	@Test
	void cp081y2MilanesaNapolitana() {
		Escandallo e = escandallo(1, "65", milanesa());

		assertThat(e.costo()).isEqualTo("3820.00");
		assertThat(e.costoPorPorcion()).isEqualTo("3820.00");
		assertThat(e.precioSugerido()).isEqualTo("10914.29");
	}

	@Test
	void cp085ConvierteGramosAKilos() {
		assertThat(item("200", Unidad.G, "0", "8400", Unidad.KG).costo()).isEqualTo("1680.00");
	}

	@Test
	void cp086LaMermaEsInformativa() {
		ItemReceta papas = item("0.250", Unidad.KG, "20", "1600", Unidad.KG);

		assertThat(papas.cantidadNeta()).isEqualTo("0.200");
		assertThat(papas.costo()).isEqualTo("400.00");
	}

	@ParameterizedTest
	@CsvSource({ "0, 333.33", "65, 952.38", "95, 6666.67" })
	void pc3VariasPorcionesSinRedondearEnElMedio(String margen, String sugerido) {
		Escandallo e = escandallo(3, margen, List.of(item("1", Unidad.KG, "1000")));

		assertThat(e.costoPorPorcion()).isEqualTo("333.33");
		assertThat(e.precioSugerido()).isEqualTo(sugerido);
	}

	@Test
	void pc3SumaSinRedondearCadaRenglon() {
		// Tres veces $ 0,004: cada renglón se ve en cero, pero juntos hacen un centavo.
		ItemReceta pizca = item("0.001", Unidad.KG, "4");

		assertThat(pizca.costo()).isEqualTo("0.00");
		assertThat(escandallo(1, "0", List.of(pizca, pizca, pizca)).costo()).isEqualTo("0.01");
	}

	@Test
	void pc3SinIngredientesOConUnoSinPrecioNoHayCosto() {
		Escandallo incompleto = escandallo(1, "65",
				List.of(item("1", Unidad.KG, "1000"), item("1", Unidad.KG, null)));

		for (Escandallo e : List.of(escandallo(1, "65", List.of()), incompleto)) {
			assertThat(e.costo()).isNull();
			assertThat(e.costoPorPorcion()).isNull();
			assertThat(e.precioSugerido()).isNull();
		}
		assertThat(incompleto.items().get(0).costo()).isEqualTo("1000.00");
		assertThat(incompleto.items().get(1).costo()).isNull();
		assertThat(incompleto.peso(incompleto.items().get(0))).isNull();
	}

	@Test
	void pc2PesoDeCadaInsumoEnElCosto() {
		Escandallo e = escandallo(1, "65", milanesa());

		assertThat(e.items().stream().map(e::peso)).extracting(BigDecimal::toPlainString)
			.containsExactly("44.0", "13.3", "10.5", "9.9", "8.6", "5.5", "3.1", "2.9", "2.2");
	}

	@Test
	void pc2MientrasSeCargaFaltanDatos() {
		Escandallo e = new Escandallo(null, null, List.of(item("1", Unidad.KG, "1000")));
		assertThat(e.costo()).isEqualTo("1000.00");
		assertThat(e.costoPorPorcion()).isNull();
		assertThat(e.precioSugerido()).isNull();

		ItemReceta sinCantidad = item(null, Unidad.KG, "1000");
		assertThat(sinCantidad.costo()).isNull();
		assertThat(sinCantidad.cantidadNeta()).isNull();
	}

}
