package ar.com.scandalo.id.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ar.com.scandalo.id.dominio.Sugerencias.Candidato;
import ar.com.scandalo.in.dominio.Unidad;

/** Qué insumo se propone para cada renglón (ID-3). */
class SugerenciasTest {

	private final Map<String, Candidato> insumos = new LinkedHashMap<>();

	SugerenciasTest() {
		for (String nombre : List.of("Harina 000", "Aceite de oliva", "Aceite de girasol", "Arroz", "Sal",
				"Tomates", "Azúcar")) {
			insumos.put(nombre, new Candidato(UUID.randomUUID(), nombre,
					nombre.startsWith("Aceite") ? Unidad.L : Unidad.KG));
		}
	}

	private String sugerido(String descripcion, Unidad unidad, Map<String, UUID> compras) {
		UUID id = new Sugerencias(List.copyOf(insumos.values()), compras).para(descripcion, unidad);
		return insumos.values().stream().filter(c -> c.id().equals(id)).map(Candidato::nombre).findFirst().orElse(null);
	}

	@ParameterizedTest
	@CsvSource({ "HARINA 000 X 25 KG, KG, Harina 000", "ACEITE OLIVA 1 L, L, Aceite de oliva",
			"ARROZ LARGO FINO 1 KG, KG, Arroz", "TOMATE PERITA, KG, Tomates", "Azucar común, G, Azúcar",
			"MANTECA SIN SAL, KG,", "HARINA 0000 X 25 KG, KG,", "ACEITE, L,", "ARROZ, UNIDAD,", "---, KG,",
			"DETERGENTE 5 L, L," })
	void porNombre(String descripcion, Unidad unidad, String esperado) {
		assertThat(sugerido(descripcion, unidad, Map.of())).isEqualTo(esperado);
	}

	@Test
	void sinUnidadLeidaTambienSugiere() {
		assertThat(sugerido("SAL FINA", null, Map.of())).isEqualTo("Sal");
	}

	@Test
	void ganaElNombreMasCompletoYElEmpateNoSugiere() {
		insumos.put("Arroz largo", new Candidato(UUID.randomUUID(), "Arroz largo", Unidad.KG));
		assertThat(sugerido("ARROZ LARGO FINO", Unidad.KG, Map.of())).isEqualTo("Arroz largo");
		insumos.put("Arroz fino", new Candidato(UUID.randomUUID(), "Arroz fino", Unidad.KG));
		assertThat(sugerido("ARROZ LARGO FINO", Unidad.KG, Map.of())).isNull();
	}

	@Test
	void laCompraAnteriorGanaSiLaUnidadSirve() {
		Map<String, UUID> compras = Map.of(Sugerencias.clave("Ace. Gir. Premium"),
				insumos.get("Aceite de girasol").id(), Sugerencias.clave("ARROZ X"), UUID.randomUUID());
		assertThat(sugerido("ACE GIR  PREMIUM", Unidad.L, compras)).isEqualTo("Aceite de girasol");
		assertThat(sugerido("ACE GIR PREMIUM", Unidad.KG, compras)).isNull();
		// El insumo de esa compra ya no existe.
		assertThat(sugerido("ARROZ X", Unidad.KG, compras)).isEqualTo("Arroz");
	}

	@Test
	void unNombreSinPalabrasNoRompe() {
		insumos.put("De la", new Candidato(UUID.randomUUID(), "De la", Unidad.KG));
		assertThat(Arrays.asList(sugerido("DE LA", Unidad.KG, Map.of()))).containsOnlyNulls();
	}

}
