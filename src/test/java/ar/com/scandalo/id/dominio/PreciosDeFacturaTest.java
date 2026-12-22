package ar.com.scandalo.id.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.in.dominio.Unidad;

/** Precio que deja una factura en cada insumo (ID-3, IN-2, IN-7). */
class PreciosDeFacturaTest {

	private static final UUID INSUMO = UUID.randomUUID();

	private static ItemRevisado item(String cantidad, Unidad unidad, String subtotal) {
		return new ItemRevisado("x", new BigDecimal(cantidad), unidad, null, new BigDecimal(subtotal), false, false,
				INSUMO);
	}

	private static BigDecimal precio(Unidad unidad, ItemRevisado... items) {
		return PreciosDeFactura.calcular(List.of(items), Map.of(INSUMO, unidad)).get(INSUMO);
	}

	@Test
	void cp051ImporteDivididoCantidad() {
		assertThat(precio(Unidad.KG, item("25", Unidad.KG, "24500"))).isEqualTo("980.00");
	}

	@Test
	void in7ConvierteALaUnidadDelInsumo() {
		assertThat(precio(Unidad.G, item("0.5", Unidad.KG, "890"))).isEqualTo("1.78");
		assertThat(precio(Unidad.L, item("500", Unidad.ML, "2060"))).isEqualTo("4120.00");
	}

	@Test
	void elMismoInsumoDosVecesDaElPromedioPorCantidad() {
		assertThat(precio(Unidad.KG, item("10", Unidad.KG, "9000"), item("30", Unidad.KG, "30000")))
			.isEqualTo("975.00");
		assertThat(precio(Unidad.KG, item("1", Unidad.KG, "1000"), item("500", Unidad.G, "800"))).isEqualTo("1200.00");
	}

	@Test
	void redondeaAlCentavo() {
		assertThat(precio(Unidad.KG, item("3", Unidad.KG, "100"))).isEqualTo("33.33");
		assertThat(precio(Unidad.KG, item("8", Unidad.KG, "1"))).isEqualTo("0.13");
	}

}
