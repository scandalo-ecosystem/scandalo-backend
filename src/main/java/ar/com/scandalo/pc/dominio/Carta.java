package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Carta del local que se está importando (PC-6). {@code motivo} dice por qué no se pudo leer; {@code platos}
 * viene vacío hasta que está por revisar.
 */
public record Carta(UUID id, Estado estado, String motivo, Instant cargada, String archivo, List<Leido> platos) {

	public enum Estado {

		LEYENDO, POR_REVISAR, CON_ERROR

	}

	/** {@code existente}: el negocio ya tiene un plato con ese nombre. */
	public record Leido(String nombre, CategoriaPlato categoria, BigDecimal precio, boolean dudoso,
			boolean existente) {
	}

	/** Plato ya revisado; {@code precio} es null si no tiene. */
	public record Revisado(String nombre, CategoriaPlato categoria, BigDecimal precio) {
	}

}
