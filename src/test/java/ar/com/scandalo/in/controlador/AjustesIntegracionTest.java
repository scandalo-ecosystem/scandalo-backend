package ar.com.scandalo.in.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.servicio.ServicioStock;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Mermas y recuentos (CU-20, IN-6, IN-7, AN-1, RNF-12, SG-8, CP-11, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AjustesIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	private UUID ana;

	private UUID resto;

	private UUID queso;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = crearNegocio();
		queso = jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, stock_minimo)
				values (:n, 'Queso', 'KG', 10) returning id""").param("n", resto).query(UUID.class).single();
	}

	private UUID crearNegocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	/** {@code motivo} va entre comillas o es null. */
	private MvcTestResult ajustar(String tipo, String cantidad, String unidad, String motivo, String visto) {
		return enviar("""
				{"ingredienteId": "%s", "tipo": "%s", "cantidad": %s, "unidad": "%s", "motivo": %s,
				 "stockVisto": %s}""".formatted(queso, tipo, cantidad, unidad, motivo, visto));
	}

	private MvcTestResult enviar(String cuerpo) {
		return mvc.post()
			.uri("/ajustes")
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult merma(String cantidad, String visto) {
		return ajustar("MERMA", cantidad, "KG", "\"Vencimiento\"", visto);
	}

	private MvcTestResult recuento(String cantidad, String visto) {
		return ajustar("RECUENTO", cantidad, "KG", "null", visto);
	}

	private void hay(String cantidad) {
		assertThat(recuento(cantidad, "null")).hasStatusOk();
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	/** «tipo cantidad resultante motivo», en orden, y comprueba que el stock vigente sea el último. */
	private List<String> movimientos() {
		assertThat(jdbc.sql("""
				select stock_actual - coalesce((select sum(cantidad) from public.movimientos_stock
				    where ingrediente_id = i.id), 0) from public.ingredientes i where id = :id""")
			.param("id", queso)
			.query(BigDecimal.class)
			.single()).isEqualByComparingTo("0");
		return jdbc.sql("""
				select concat_ws(' ', tipo_movimiento, trim_scale(cantidad), trim_scale(stock_resultante), motivo)
				from public.movimientos_stock where ingrediente_id = :id order by fecha, id""")
			.param("id", queso)
			.query(String.class)
			.list();
	}

	private List<String> alertas() {
		return jdbc.sql("""
				select concat_ws(' ', resuelta, mensaje) from public.alertas
				where negocio_id = :n and tipo_alerta = 'STOCK_BAJO' order by created_at, id""")
			.param("n", resto)
			.query(String.class)
			.list();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje, String... detalles) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
		assertThat(r).bodyJson().extractingPath("$.detalles").asArray().containsExactly((Object[]) detalles);
	}

	@ParameterizedTest
	@CsvSource({ "DUENO", "ENCARGADO", "COCINERO" })
	void in6MermaPorVencimiento(String rol) {
		hay("12");
		rol(rol);
		assertThat(merma("2", "12")).hasStatusOk()
			.bodyJson()
			.isStrictlyEqualTo("{\"stock\": 10.000, \"cambio\": -2.000}");
		assertThat(movimientos()).containsExactly("AJUSTE_RECUENTO 12 12 Stock inicial",
				"AJUSTE_MERMA -2 10 Vencimiento");
		assertThat(mvc.get()
			.uri("/ingredientes/" + queso + "/movimientos")
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())).bodyJson().isLenientlyEqualTo("""
					{"total": 2, "movimientos": [{"tipo": "AJUSTE_MERMA", "motivo": "Vencimiento", "usuario": "Ana",
					 "cantidad": -2.000, "resultante": 10.000}, {"motivo": "Stock inicial"}]}""");
	}

	@ParameterizedTest
	@CsvSource({ "null", "'\"   \"'" })
	void in6LaMermaPideElMotivo(String motivo) {
		hay("12");
		esError(ajustar("MERMA", "2", "KG", motivo, "12"), 400, ServicioStock.FALTA_MOTIVO, "motivo");
		assertThat(movimientos()).hasSize(1);
	}

	@Test
	void in6ElMotivoSeGuardaSinEspaciosDeMasYHastaElLargoDeLaColumna() {
		hay("12");
		assertThat(ajustar("MERMA", "1", "KG", "\"  Se cortó   la luz \"", "12")).hasStatusOk();
		assertThat(ajustar("RECUENTO", "10", "KG", "\"" + "a".repeat(120) + "\"", "11")).hasStatusOk();
		esError(ajustar("MERMA", "1", "KG", "\"" + "a".repeat(121) + "\"", "10"), 400,
				ManejadorDeErrores.DATOS_INVALIDOS, "motivo");
		assertThat(movimientos()).element(1).isEqualTo("AJUSTE_MERMA -1 11 Se cortó la luz");
	}

	@Test
	void in7MermaEnGramos() {
		hay("12");
		assertThat(ajustar("MERMA", "500", "G", "\"Rotura\"", "12.000")).hasStatusOk();
		assertThat(movimientos()).last().isEqualTo("AJUSTE_MERMA -0.5 11.5 Rotura");
	}

	@Test
	void in6MermaMayorQueElStock() {
		hay("3");
		assertThat(merma("5", "3")).hasStatusOk();
		assertThat(movimientos()).last().isEqualTo("AJUSTE_MERMA -5 -2 Vencimiento");
		// El recuento lo corrige, también a cero.
		assertThat(recuento("0", "-2")).hasStatusOk();
		assertThat(movimientos()).last().isEqualTo("AJUSTE_RECUENTO 2 0 Recuento físico");
	}

	@Test
	void in6CantidadesInvalidas() {
		hay("12");
		esError(merma("0", "12"), 400, ServicioStock.CANTIDAD_INVALIDA, "cantidad");
		esError(ajustar("MERMA", "0.4", "G", "\"Rotura\"", "12"), 400, ServicioStock.CANTIDAD_INVALIDA, "cantidad");
		esError(merma("-1", "12"), 400, ServicioStock.CANTIDAD_NEGATIVA, "cantidad");
		esError(recuento("-1", "12"), 400, ServicioStock.CANTIDAD_NEGATIVA, "cantidad");
		esError(recuento("1000000000", "12"), 400, ServicioStock.STOCK_EXCEDIDO, "cantidad");
		esError(merma("null", "12"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "cantidad");
		esError(ajustar("MERMA", "1", "L", "\"Rotura\"", "12"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "unidad");
		assertThat(movimientos()).hasSize(1);
	}

	@Test
	void in6ElResultadoTieneQueEntrar() {
		hay("1");
		assertThat(merma("999999999", "1")).hasStatusOk();
		esError(merma("5", "-999999998"), 400, ServicioStock.STOCK_EXCEDIDO, "cantidad");
		esError(recuento("999999999", "-999999998"), 400, ServicioStock.STOCK_EXCEDIDO, "cantidad");
		assertThat(movimientos()).hasSize(2);
	}

	@Test
	void in6DatosQueFaltan() {
		esError(enviar("{\"tipo\": \"MERMA\"}"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "ingredienteId");
		esError(enviar("{\"ingredienteId\": \"%s\"}".formatted(queso)), 400, ManejadorDeErrores.DATOS_INVALIDOS,
				"tipo");
		esError(enviar("{\"ingredienteId\": \"%s\", \"tipo\": \"MERMA\"}".formatted(queso)), 400,
				ManejadorDeErrores.DATOS_INVALIDOS, "unidad");
	}

	@Test
	void in6RecuentoConDiferencia() {
		hay("10");
		assertThat(recuento("8.5", "10")).hasStatusOk()
			.bodyJson()
			.isStrictlyEqualTo("{\"stock\": 8.500, \"cambio\": -1.500}");
		assertThat(movimientos()).last().isEqualTo("AJUSTE_RECUENTO -1.5 8.5 Recuento físico");
	}

	@Test
	void in6RecuentoQueCoincide() {
		hay("10");
		assertThat(ajustar("RECUENTO", "10000", "G", "null", "10")).hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("{\"cambio\": 0.000}");
		assertThat(movimientos()).hasSize(1);
	}

	@Test
	void in6SinRegistrarSoloAdmiteUnRecuento() {
		rol("COCINERO");
		esError(merma("2", "null"), 409, ServicioStock.SIN_REGISTRAR);
		esError(recuento("0", "null"), 400, ServicioStock.CANTIDAD_INVALIDA, "cantidad");
		assertThat(ajustar("RECUENTO", "25", "KG", "\"Otro texto\"", "null")).hasStatusOk();
		assertThat(movimientos()).containsExactly("AJUSTE_RECUENTO 25 25 Stock inicial");
	}

	@Test
	void in6SiElStockCambioNoSeGuarda() {
		esError(recuento("5", "3"), 409, ServicioStock.CAMBIO_EL_STOCK, "stockVisto");
		hay("15");
		esError(recuento("9", "10"), 409, ServicioStock.CAMBIO_EL_STOCK, "stockVisto", "15.000");
		esError(recuento("9", "null"), 409, ServicioStock.CAMBIO_EL_STOCK, "stockVisto", "15.000");
		assertThat(movimientos()).hasSize(1);
	}

	@Test
	void in6LaMismaMermaDosVecesSeDescuentaUnaSola() {
		hay("12");
		List<CompletableFuture<Integer>> pedidos = IntStream.range(0, 2)
			.mapToObj(i -> CompletableFuture.supplyAsync(() -> merma("2", "12").getResponse().getStatus()))
			.toList();
		assertThat(pedidos.stream().map(CompletableFuture::join)).containsExactlyInAnyOrder(200, 409);
		assertThat(movimientos()).hasSize(2);
	}

	@Test
	void an1UnAjusteAbreYCierraLaAlerta() {
		hay("12");
		assertThat(alertas()).isEmpty();
		assertThat(merma("3", "12")).hasStatusOk();
		assertThat(alertas()).containsExactly("f Quedan 9 kg y el mínimo es 10 kg.");
		assertThat(recuento("11", "9")).hasStatusOk();
		assertThat(alertas()).singleElement().asString().startsWith("t ");
	}

	@Test
	void sg8ConPlanBasicoNoSePuede() {
		hay("12");
		jdbc.sql("update public.negocios set plan = 'BASICO' where id = :n").param("n", resto).update();
		esError(merma("2", "12"), 403, NegocioActivo.PLAN_AVANZADO);
		assertThat(movimientos()).hasSize(1);
	}

	@Test
	void cp12InsumoDeOtroNegocio() {
		hay("12");
		resto = crearNegocio();
		assertThat(merma("2", "12")).hasStatus(404);
		assertThat(movimientos()).hasSize(1);
	}

}
