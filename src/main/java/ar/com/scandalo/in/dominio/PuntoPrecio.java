package ar.com.scandalo.in.dominio;

import java.math.BigDecimal;
import java.time.Instant;

/** Precio que rige desde una fecha. */
public record PuntoPrecio(Instant fecha, BigDecimal precio) {
}
