package ar.com.scandalo.pc.dominio;

import java.util.UUID;

/** Plato de la carta con su receta (PC-1). {@code rutaFoto} es null si no tiene. */
public record Plato(UUID id, String nombre, CategoriaPlato categoria, boolean activo, String rutaFoto,
		Escandallo escandallo) {
}
