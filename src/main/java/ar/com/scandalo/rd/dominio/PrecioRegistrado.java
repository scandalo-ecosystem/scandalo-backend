package ar.com.scandalo.rd.dominio;

import java.math.BigDecimal;
import java.time.Instant;

/** Un precio de un insumo y desde cuándo rige. */
public record PrecioRegistrado(Instant fecha, BigDecimal precio) {
}
