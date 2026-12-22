package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Insumo de un negocio (IN-1). {@code precio} es null mientras no tenga ninguno; {@code actualizado},
 * la fecha de su último precio. La unidad queda fija cuando ya tiene precios o está en una receta.
 */
public record Ingrediente(UUID id, String nombre, Categoria categoria, Unidad unidad, BigDecimal precio,
		BigDecimal stockMinimo, BigDecimal stockDeseado, Instant actualizado, boolean unidadFija) {
}
