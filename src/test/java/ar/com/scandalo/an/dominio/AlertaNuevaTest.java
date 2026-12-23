package ar.com.scandalo.an.dominio;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ar.com.scandalo.comun.dominio.Rol;
import ar.com.scandalo.in.dominio.CostosCambiados.Cambio;
import ar.com.scandalo.in.dominio.StockCambiado;
import ar.com.scandalo.in.dominio.Unidad;
import ar.com.scandalo.pc.dominio.CategoriaPlato;
import ar.com.scandalo.pc.dominio.Escandallo;
import ar.com.scandalo.pc.dominio.InsumoUsado;
import ar.com.scandalo.pc.dominio.ItemReceta;
import ar.com.scandalo.pc.dominio.Plato;

/** CP-09. Umbrales, severidad y textos de las alertas (AN-1, AN-5). */
class AlertaNuevaTest {

	private static final BigDecimal CINCO = new BigDecimal("5.00");

	private static Cambio cambio(String nombre, Unidad unidad, String anterior, String nuevo) {
		return new Cambio(UUID.randomUUID(), nombre, unidad, anterior == null ? null : new BigDecimal(anterior),
				nuevo == null ? null : new BigDecimal(nuevo));
	}

	private static Severidad aumento(String anterior, String nuevo, String umbral) {
		return AlertaNueva
			.porAumento(cambio("Queso", Unidad.KG, anterior, nuevo), new BigDecimal(umbral), null, 0)
			.map(AlertaNueva::severidad)
			.orElse(null);
	}

	/** Plato de una porción a $ 10.000: el costo fija el margen. */
	private static Plato plato(String nombre, boolean activo, String costo, String precio, String objetivo) {
		InsumoUsado insumo = new InsumoUsado(UUID.randomUUID(), "Insumo", Unidad.KG,
				costo == null ? null : new BigDecimal(costo));
		return new Plato(UUID.randomUUID(), nombre, CategoriaPlato.PRINCIPALES, activo, null,
				new Escandallo(1, new BigDecimal(objetivo),
						List.of(new ItemReceta(insumo, BigDecimal.ONE, Unidad.KG, BigDecimal.ZERO))),
				precio == null ? null : new BigDecimal(precio), null);
	}

	@ParameterizedTest
	@CsvSource({ "10000, 10499, 5,", "10000, 10500, 5, WARNING", "10000, 11499.99, 5, WARNING",
			"10000, 11500, 5, CRITICAL", "10000, 9000, 5,", "10000, 10000, 5,", ", 10000, 5,", "10000, , 5,",
			// Con otro umbral, el triple también cambia.
			"10000, 10900, 10,", "10000, 11000, 10, WARNING", "10000, 13000, 10, CRITICAL" })
	void cp091a093AumentoDePrecio(String anterior, String nuevo, String umbral, Severidad esperada) {
		assertThat(aumento(anterior, nuevo, umbral)).isEqualTo(esperada);
	}

	@ParameterizedTest
	@CsvSource({ "3500, ", "3510, WARNING", "4500, WARNING", "4510, CRITICAL", "12000, CRITICAL" })
	void cp094a096MargenEnRiesgo(String costo, Severidad esperada) {
		assertThat(AlertaNueva.porMargen(plato("Pizza", true, costo, "10000", "65")).map(AlertaNueva::severidad))
			.isEqualTo(java.util.Optional.ofNullable(esperada));
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "KG | 4.000 | 10 | Quedan 4 kg y el mínimo es 10 kg.",
			"KG | 9.999 | 10 | Quedan 9,999 kg y el mínimo es 10 kg.",
			"UNIDAD | 1 | 12 | Queda 1 unidad y el mínimo es 12 unidades.",
			"UNIDAD | 0 | 1 | Quedan 0 unidades y el mínimo es 1 unidad.",
			"KG | -2 | 10 | El stock quedó en -2 kg y el mínimo es 10 kg.", "KG | 10 | 10 |", "KG | | 10 |", "KG | 4 | |" })
	void an1StockDebajoDelMinimo(Unidad unidad, BigDecimal stock, BigDecimal minimo, String mensaje) {
		var alerta = AlertaNueva
			.porStock(new StockCambiado.Estado(UUID.randomUUID(), "Queso mozzarella", unidad, stock, minimo));
		assertThat(alerta.map(AlertaNueva::mensaje)).isEqualTo(java.util.Optional.ofNullable(mensaje));
		alerta.ifPresent(a -> {
			assertThat(a.titulo()).isEqualTo("Stock bajo: Queso mozzarella");
			assertThat(a.severidad()).isEqualTo(Severidad.WARNING);
		});
	}

	@Test
	void an1TextoDelAumento() {
		Cambio queso = cambio("Queso mozzarella", Unidad.KG, "5627.00", "6330.00");

		AlertaNueva factura = AlertaNueva.porAumento(queso, CINCO, "Lácteos del Sur", 6).orElseThrow();
		assertThat(factura.titulo()).isEqualTo("Queso mozzarella aumentó 12,5%");
		assertThat(factura.mensaje())
			.isEqualTo("Lácteos del Sur lo facturó a $ 6.330 por kg (antes $ 5.627). Afecta el costo de 6 platos.");
		assertThat(factura.entidadId()).isEqualTo(queso.insumoId());

		assertThat(AlertaNueva.porAumento(queso, CINCO, null, 1).orElseThrow().mensaje())
			.isEqualTo("Pasó de $ 5.627 a $ 6.330 por kg. Afecta el costo de 1 plato.");
		assertThat(AlertaNueva.porAumento(cambio("Huevos", Unidad.UNIDAD, "100", "250.50"), CINCO, null, 0)
			.orElseThrow()
			.mensaje()).isEqualTo("Pasó de $ 100 a $ 250,50 por unidad.");
	}

	@ParameterizedTest
	@CsvSource({ "G, g", "L, L", "ML, ml" })
	void an1NombreDeLaUnidad(Unidad unidad, String nombre) {
		assertThat(AlertaNueva.porAumento(cambio("Sal", unidad, "1", "2"), CINCO, null, 0).orElseThrow().mensaje())
			.endsWith(" por " + nombre + ".");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = {
			"4730 | 65 | quedó con margen de 52,7% | Está 12,3 puntos debajo del margen objetivo de 65%.",
			"3504 | 65 | quedó con margen de 64,96% | Está 0,04 puntos debajo del margen objetivo de 65%.",
			"3350 | 67.5 | quedó con margen de 66,5% | Está 1,0 punto debajo del margen objetivo de 67,5%." })
	void an1TextoDelMargen(String costo, String objetivo, String titulo, String mensaje) {
		AlertaNueva a = AlertaNueva.porMargen(plato("Salmón grillado", true, costo, "10000", objetivo)).orElseThrow();

		assertThat(a.titulo()).isEqualTo("Salmón grillado " + titulo);
		assertThat(a.mensaje()).isEqualTo(mensaje + " Revisá el precio de carta o la receta.");
	}

	@Test
	void an1SinAlertaDeMargen() {
		assertThat(AlertaNueva.porMargen(plato("Inactivo", false, "9000", "10000", "65"))).isEmpty();
		assertThat(AlertaNueva.porMargen(plato("Sin costo", true, null, "10000", "65"))).isEmpty();
		assertThat(AlertaNueva.porMargen(plato("Sin precio", true, "9000", null, "65"))).isEmpty();
	}

	@Test
	void an1UnNombreLargoSeRecorta() {
		String titulo = AlertaNueva.porMargen(plato("a".repeat(120), true, "9000", "10000", "65")).orElseThrow().titulo();

		assertThat(titulo).hasSize(120).endsWith("a… quedó con margen de 10,0%");
	}

	@Test
	void an5QueVeCadaRol() {
		assertThat(TipoAlerta.visibles(Rol.DUENO)).containsExactly(TipoAlerta.values());
		assertThat(TipoAlerta.visibles(Rol.ENCARGADO)).hasSize(3).doesNotContain(TipoAlerta.MARGEN_EN_RIESGO);
		assertThat(TipoAlerta.visibles(Rol.COCINERO)).isEmpty();
	}

}
