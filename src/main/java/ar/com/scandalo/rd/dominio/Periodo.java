package ar.com.scandalo.rd.dominio;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;

/** Los días que abarca un reporte, los dos incluidos (RD-2, RD-3). */
public record Periodo(LocalDate desde, LocalDate hasta) {

	/** Vacío si {@code nombre} no es uno de los que se ofrecen. */
	public static Optional<Periodo> de(String nombre, LocalDate hoy) {
		return Optional.ofNullable(switch (nombre) {
			case "mes-actual" -> new Periodo(hoy.withDayOfMonth(1), hoy);
			case "mes-anterior" ->
				new Periodo(hoy.withDayOfMonth(1).minusMonths(1), hoy.withDayOfMonth(1).minusDays(1));
			case "6-meses" -> new Periodo(hoy.minusMonths(6), hoy);
			case "12-meses" -> new Periodo(hoy.minusMonths(12), hoy);
			default -> null;
		});
	}

	public Instant comienzo(ZoneId zona) {
		return desde.atStartOfDay(zona).toInstant();
	}

	/** El primer instante que ya no cuenta. */
	public Instant fin(ZoneId zona) {
		return hasta.plusDays(1).atStartOfDay(zona).toInstant();
	}

}
