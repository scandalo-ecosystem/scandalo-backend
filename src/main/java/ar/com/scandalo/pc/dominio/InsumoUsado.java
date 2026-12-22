package ar.com.scandalo.pc.dominio;

import java.math.BigDecimal;
import java.util.UUID;

import ar.com.scandalo.in.dominio.Unidad;

/** Lo que una receta necesita de un insumo. {@code precio} es el costo vigente por {@code unidad}; null, sin precio. */
public record InsumoUsado(UUID id, String nombre, Unidad unidad, BigDecimal precio) {
}
