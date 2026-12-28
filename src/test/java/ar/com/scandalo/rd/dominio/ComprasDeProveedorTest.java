package ar.com.scandalo.rd.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.rd.dominio.ComprasDeProveedor.InsumoComprado;
import ar.com.scandalo.rd.dominio.ComprasDeProveedor.Renglon;

/** Cantidades y variación de lo comprado a un proveedor (RD-3). */
class ComprasDeProveedorTest {

	private static final UUID QUESO = new UUID(0, 1);

	private static final UUID LECHE = new UUID(0, 2);

	private static final UUID ANTERIOR = new UUID(1, 0);

	private static final UUID UNO = new UUID(1, 1);

	private static final UUID DOS = new UUID(1, 2);

	private static Renglon renglon(UUID factura, UUID insumo, String cantidad, Unidad unidad, String precio,
			String subtotal) {
		return new Renglon(new UUID(9, 9), factura, !factura.equals(ANTERIOR), insumo,
				insumo.equals(QUESO) ? "Queso" : "Leche", insumo.equals(QUESO) ? Unidad.KG : Unidad.L,
				numero(cantidad), unidad, numero(precio), numero(subtotal));
	}

	private static BigDecimal numero(String n) {
		return n == null ? null : new BigDecimal(n);
	}

	private static BigDecimal variacion(Renglon... renglones) {
		return ComprasDeProveedor.de(List.of(renglones)).variacion();
	}

	@Test
	void rd3SumaEnLaUnidadDelInsumoYOrdenaPorMonto() {
		ComprasDeProveedor compras = ComprasDeProveedor.de(List.of(renglon(UNO, LECHE, "1", Unidad.L, "900", "900"),
				renglon(UNO, QUESO, "2", Unidad.KG, "8000", "16000"), renglon(DOS, QUESO, "500", Unidad.G, "8.8", "4400")));

		assertThat(compras.insumos()).extracting(InsumoComprado::nombre).containsExactly("Queso", "Leche");
		assertThat(compras.insumos().getFirst().cantidad()).isEqualByComparingTo("2.5");
		assertThat(compras.insumos().getFirst().monto()).isEqualByComparingTo("20400");
		assertThat(compras.insumos().getFirst().variacion()).isEqualByComparingTo("10");
		assertThat(compras.insumos().getLast().variacion()).isNull();
		assertThat(compras.variacion()).isEqualByComparingTo("10");
		assertThat(compras.montoDeInsumos()).isEqualByComparingTo("21300");
	}

	@Test
	void rd3ComparaConLaUltimaCompraAnteriorSinSumarla() {
		ComprasDeProveedor compras = ComprasDeProveedor.de(List.of(renglon(ANTERIOR, QUESO, "9", Unidad.KG, "8000", "72000"),
				renglon(ANTERIOR, LECHE, "9", Unidad.L, "500", "4500"), renglon(UNO, QUESO, "1", Unidad.KG, "8400", "8400"),
				renglon(DOS, QUESO, "1", Unidad.KG, "8800", "8800")));

		assertThat(compras.insumos()).singleElement()
			.satisfies(q -> assertThat(q.cantidad()).isEqualByComparingTo("2"))
			.satisfies(q -> assertThat(q.monto()).isEqualByComparingTo("17200"))
			.satisfies(q -> assertThat(q.variacion()).isEqualByComparingTo("10"));
	}

	@Test
	void rd3PromedioConElMismoPeso() {
		assertThat(variacion(renglon(ANTERIOR, QUESO, "1", Unidad.KG, "1000", "1000"),
				renglon(ANTERIOR, LECHE, "1", Unidad.L, "500", "500"),
				renglon(UNO, QUESO, "50", Unidad.KG, "1100", "55000"),
				renglon(UNO, LECHE, "1", Unidad.L, "500", "500")))
			.isEqualByComparingTo("5");
	}

	@Test
	void rd3DosRenglonesDeUnaFacturaSonUnaSolaCompra() {
		assertThat(variacion(renglon(UNO, QUESO, "1", Unidad.KG, "1000", "1000"),
				renglon(UNO, QUESO, "1", Unidad.KG, "1300", "1300")))
			.isNull();
	}

	@Test
	void rd3RenglonesIncompletos() {
		ComprasDeProveedor compras = ComprasDeProveedor.de(List.of(renglon(UNO, QUESO, null, null, null, "700"),
				renglon(DOS, QUESO, "3", Unidad.KG, "100", null)));
		assertThat(compras.insumos().getFirst().cantidad()).isEqualByComparingTo("3");
		assertThat(compras.insumos().getFirst().monto()).isEqualByComparingTo("700");
		assertThat(compras.variacion()).isNull();
		assertThat(ComprasDeProveedor.de(List.of()).variacion()).isNull();
	}

}
