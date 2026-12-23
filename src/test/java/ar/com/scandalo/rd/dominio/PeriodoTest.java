package ar.com.scandalo.rd.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Períodos de los reportes (RD-2, RD-3). */
class PeriodoTest {

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	@ParameterizedTest
	@CsvSource({ "mes-actual, 2026-12-23, 2026-12-01, 2026-12-23", "mes-anterior, 2026-12-23, 2026-11-01, 2026-11-30",
			"mes-anterior, 2027-01-31, 2026-12-01, 2026-12-31", "6-meses, 2026-08-31, 2026-02-28, 2026-08-31",
			"12-meses, 2026-12-23, 2025-12-23, 2026-12-23" })
	void rd2Periodos(String nombre, LocalDate hoy, LocalDate desde, LocalDate hasta) {
		assertThat(Periodo.de(nombre, hoy)).contains(new Periodo(desde, hasta));
	}

	@Test
	void rd2PeriodoInvalido() {
		assertThat(Periodo.de("siempre", LocalDate.of(2026, 12, 23))).isEmpty();
	}

	@Test
	void rd2LosDiasSonLosDeArgentina() {
		Periodo p = new Periodo(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30));
		assertThat(p.comienzo(ZONA)).hasToString("2026-11-01T03:00:00Z");
		assertThat(p.fin(ZONA)).hasToString("2026-12-01T03:00:00Z");
	}

}
