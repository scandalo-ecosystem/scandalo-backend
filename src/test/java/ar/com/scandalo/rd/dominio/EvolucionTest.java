package ar.com.scandalo.rd.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/** Evolución del costo de insumos (RD-1). */
class EvolucionTest {

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	private static PreciosDeInsumo insumo(String... fechaYPrecio) {
		return new PreciosDeInsumo(UUID.randomUUID(), "Insumo",
				Stream.of(fechaYPrecio)
					.map(f -> f.split(" "))
					.map(f -> new PrecioRegistrado(Instant.parse(f[0]), new BigDecimal(f[1])))
					.toList());
	}

	private static List<String> puntos(PreciosDeInsumo... insumos) {
		return Evolucion.de(List.of(insumos), LocalDate.parse("2026-06-01"), LocalDate.parse("2026-07-01"), ZONA)
			.stream()
			.map(p -> p.dia() + " " + p.variacion())
			.toList();
	}

	@Test
	void todosPesanIgual() {
		assertThat(puntos(insumo("2026-05-01T12:00:00Z 100", "2026-06-10T12:00:00Z 110"),
				insumo("2026-05-20T12:00:00Z 9000")))
			.containsExactly("2026-06-01 0.0", "2026-06-10 5.0", "2026-07-01 5.0");
	}

	@Test
	void unInsumoNuevoNoMueveElPromedioAlAparecer() {
		assertThat(puntos(insumo("2026-05-01T12:00:00Z 100", "2026-06-05T12:00:00Z 120"),
				insumo("2026-06-15T12:00:00Z 50", "2026-06-20T12:00:00Z 55")))
			.containsExactly("2026-06-01 0.0", "2026-06-05 10.0", "2026-06-20 15.0", "2026-07-01 15.0");
	}

	@Test
	void elDiaEsElDeArgentina() {
		// Las 2 UTC del 11 son las 23 del 10.
		assertThat(puntos(insumo("2026-05-01T12:00:00Z 100", "2026-06-11T02:00:00Z 90")))
			.containsExactly("2026-06-01 0.0", "2026-06-10 -10.0", "2026-07-01 -10.0");
	}

	@Test
	void empiezaEnCeroAunqueElPrecioCambieElPrimerDia() {
		assertThat(puntos(insumo("2026-05-01T12:00:00Z 100", "2026-06-01T12:00:00Z 200", "2026-06-03T12:00:00Z 220")))
			.containsExactly("2026-06-01 0.0", "2026-06-03 10.0", "2026-07-01 10.0");
	}

	@Test
	void unPrecioEnCeroNoSePuedeComparar() {
		assertThat(puntos(insumo("2026-05-01T12:00:00Z 0", "2026-06-10T12:00:00Z 110"))).isEmpty();
		assertThat(puntos()).isEmpty();
	}

}
