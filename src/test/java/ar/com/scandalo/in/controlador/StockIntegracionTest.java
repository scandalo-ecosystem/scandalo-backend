package ar.com.scandalo.in.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.servicio.ServicioIngredientes;
import ar.com.scandalo.in.servicio.ServicioStock;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Stock, sus movimientos y su alerta (IN-4, ID-3, ID-5, AN-1, AN-4, RNF-12, SG-8, CP-05.1, CP-06.1, CP-11, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class StockIntegracionTest {

	private static final LocalDate HOY = LocalDate.now(ZoneId.of("America/Argentina/Buenos_Aires"));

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

	private UUID mayorista;

	private UUID queso;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
		mayorista = proveedor("Mayorista", "30-71234567-1");
		queso = insumo("Queso mozzarella", "KG");
	}

	private UUID proveedor(String nombre, String cuit) {
		return jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit) values (:n, :r, :c) returning id""")
			.param("n", resto)
			.param("r", nombre)
			.param("c", cuit)
			.query(UUID.class)
			.single();
	}

	private UUID insumo(String nombre, String unidad) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida) values (:n, :nombre, :u)
				returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("u", unidad)
			.query(UUID.class)
			.single();
	}

	private MvcTestResult pedir(HttpMethod metodo, String uri, String cuerpo) {
		return mvc.method(metodo)
			.uri(uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult ver(String uri) {
		return pedir(HttpMethod.GET, uri, "");
	}

	private MvcTestResult editarQueso(String datos) {
		return pedir(HttpMethod.PUT, "/ingredientes/" + queso, """
				{"nombre": "Queso mozzarella", "categoria": "LACTEOS", "unidad": "KG"%s}""".formatted(datos));
	}

	private void inicial(String cantidad) {
		assertThat(editarQueso(", \"stockActual\": " + cantidad)).hasStatus(204);
	}

	/** Con mínimo de 10 kg y 4 kg cargados. */
	private void quesoBajo() {
		assertThat(editarQueso(", \"stockMinimo\": 10, \"stockActual\": 4")).hasStatus(204);
	}

	private static String item(UUID insumo, String cantidad, String unidad) {
		return """
				{"descripcion": "Renglón", "cantidad": %s, "unidad": "%s", "precio": 100, "subtotal": 100,
				 "dudoso": false, "excluido": false, "ingredienteId": "%s"}""".formatted(cantidad, unidad, insumo);
	}

	private MvcTestResult confirmar(String tipo, String numero, UUID proveedor, LocalDate fecha, Boolean yaEntro,
			String... items) {
		return pedir(HttpMethod.POST, "/comprobantes/manuales/confirmar", """
				{"tipo": "%s", "proveedorId": "%s", "numero": "%s", "fecha": "%s", "total": 1000, "yaEntro": %s,
				 "items": [%s]}""".formatted(tipo, proveedor, numero, fecha, yaEntro, String.join(",", items)));
	}

	private UUID confirmado(String tipo, String numero, String... items) {
		assertThat(confirmar(tipo, numero, mayorista, HOY, null, items)).hasStatus(204);
		return id(numero);
	}

	private UUID id(String numero) {
		return jdbc.sql("select id from public.comprobantes where negocio_id = :n and numero_comprobante = :num")
			.param("n", resto)
			.param("num", numero)
			.query(UUID.class)
			.single();
	}

	private MvcTestResult anular(UUID id) {
		return pedir(HttpMethod.POST, "/comprobantes/" + id + "/anular", "");
	}

	private void plan(String plan) {
		assertThat(pedir(HttpMethod.PUT, "/negocios/" + resto + "/plan",
				"{\"plan\": \"%s\", \"quitar\": []}".formatted(plan))).hasStatus2xxSuccessful();
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	private void stockEs(UUID insumo, String esperado) {
		assertThat(jdbc.sql("select stock_actual from public.ingredientes where id = :id")
			.param("id", insumo)
			.query(BigDecimal.class)
			.single()).isEqualByComparingTo(esperado);
	}

	/** «tipo cantidad resultante», en orden. */
	private List<String> movimientos(UUID insumo) {
		return jdbc.sql("""
				select concat_ws(' ', tipo_movimiento, trim_scale(cantidad), trim_scale(stock_resultante))
				from public.movimientos_stock where ingrediente_id = :id order by fecha, id""")
			.param("id", insumo)
			.query(String.class)
			.list();
	}

	/** «resuelta leída mensaje» de las alertas de stock. */
	private List<String> alertas() {
		return jdbc.sql("""
				select concat_ws(' ', resuelta, leida, mensaje) from public.alertas
				where negocio_id = :n and tipo_alerta = 'STOCK_BAJO' order by created_at, id""")
			.param("n", resto)
			.query(String.class)
			.list();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	@Test
	void in4StockInicialConSuMovimiento() {
		assertThat(ver("/ingredientes")).bodyJson().isLenientlyEqualTo("""
				{"conStock": true, "insumos": [{"unidadFija": false, "stock": null}]}""");
		inicial("25");
		assertThat(ver("/ingredientes")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"unidadFija": true, "stock": {"cantidad": 25.000, "bajo": false}}]}""");
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).bodyJson().isLenientlyEqualTo("""
				{"unidad": "KG", "total": 1, "stock": {"cantidad": 25.000}, "movimientos": [{"tipo": "AJUSTE_RECUENTO",
				 "cantidad": 25.000, "resultante": 25.000, "motivo": "Stock inicial", "usuario": "Ana",
				 "comprobante": null}]}""");
		esError(editarQueso(", \"stockActual\": 30"), 409, ServicioStock.CON_MOVIMIENTOS);
		stockEs(queso, "25");
	}

	@Test
	void in4StockInicialAlCrearElInsumo() {
		assertThat(pedir(HttpMethod.POST, "/ingredientes",
				"{\"nombre\": \"Sal\", \"unidad\": \"KG\", \"stockActual\": 2.5}")).hasStatus(201);
		assertThat(ver("/ingredientes?buscar=sal")).bodyJson().isLenientlyEqualTo("""
				{"insumos": [{"nombre": "Sal", "stock": {"cantidad": 2.500}}]}""");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "-3", "0.0001" })
	void in4StockInicialMayorQueCero(String cantidad) {
		esError(editarQueso(", \"stockActual\": " + cantidad), 400, ServicioStock.INICIAL_INVALIDO);
		assertThat(movimientos(queso)).isEmpty();
	}

	@Test
	void in4CantidadQueNoEntra() {
		esError(editarQueso(", \"stockActual\": 1000000000"), 400, ServicioStock.STOCK_EXCEDIDO);
		inicial("999999999");
		esError(confirmar("REMITO", "R-1", mayorista, HOY, null, item(queso, "5", "KG")), 400,
				ServicioStock.STOCK_EXCEDIDO);
		stockEs(queso, "999999999");
	}

	@Test
	void in4LaUnidadQuedaFija() {
		inicial("5");
		esError(pedir(HttpMethod.PUT, "/ingredientes/" + queso,
				"{\"nombre\": \"Queso mozzarella\", \"categoria\": \"LACTEOS\", \"unidad\": \"UNIDAD\"}"), 409,
				ServicioIngredientes.UNIDAD_CON_STOCK);
		assertThat(editarQueso("")).hasStatus(204);
	}

	@Test
	void in4SeEliminaConSuStockInicial() {
		quesoBajo();
		assertThat(alertas()).hasSize(1);
		assertThat(pedir(HttpMethod.DELETE, "/ingredientes/" + queso, "")).hasStatus(204);
		assertThat(movimientos(queso)).isEmpty();
		assertThat(alertas()).isEmpty();
	}

	@Test
	void in4LaCompraSumaAlStock() {
		inicial("7");
		UUID id = confirmado("FACTURA", "F-1", item(queso, "5", "KG"));
		stockEs(queso, "12");
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).bodyJson().isLenientlyEqualTo("""
				{"total": 2, "movimientos": [{"tipo": "ENTRADA_COMPRA", "cantidad": 5.000, "resultante": 12.000,
				 "comprobante": {"id": "%s", "tipo": "FACTURA", "numero": "F-1", "proveedor": "Mayorista"}},
				 {"motivo": "Stock inicial"}]}""".formatted(id));
	}

	/** CP-05.1 y CP-06.1: la factura del ejemplo suma en sus cuatro insumos y al anularla vuelven. */
	@Test
	void cp051Cp061FacturaConCuatroItems() {
		List<UUID> insumos = Stream.of("Harina", "Aceite", "Arroz", "Sal").map(n -> insumo(n, "KG")).toList();
		UUID id = confirmado("FACTURA", "MM-002154",
				insumos.stream().map(i -> item(i, "3", "KG")).toArray(String[]::new));
		insumos.forEach(i -> assertThat(movimientos(i)).containsExactly("ENTRADA_COMPRA 3 3"));
		assertThat(ver("/comprobantes/" + id + "/detalle")).bodyJson()
			.extractingPath("$.stock[0]")
			.asMap()
			.containsEntry("insumo", "Aceite")
			.containsEntry("sumado", 3.0)
			.containsEntry("vigente", 3.0)
			.containsEntry("alAnular", 0.0);
		assertThat(anular(id)).hasStatus(204);
		insumos.forEach(
				i -> assertThat(movimientos(i)).containsExactly("ENTRADA_COMPRA 3 3", "REVERSION_COMPRA -3 0"));
	}

	@Test
	void in4UnRemitoSumaStockYNoCambiaPrecios() {
		confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		stockEs(queso, "5");
		assertThat(ver("/ingredientes")).bodyJson().extractingPath("$.insumos[0].precio").isNull();
	}

	@Test
	void in7VariosRenglonesSonUnSoloMovimiento() {
		confirmado("REMITO", "R-1", item(queso, "500", "G"), item(queso, "2", "KG"),
				item(queso, "9", "KG").replace("\"excluido\": false", "\"excluido\": true"));
		assertThat(movimientos(queso)).containsExactly("ENTRADA_COMPRA 2.5 2.5");
	}

	@Test
	void in4LoQueSeRedondeaACeroNoEsUnMovimiento() {
		confirmado("REMITO", "R-1", item(queso, "0.4", "G"));
		assertThat(movimientos(queso)).isEmpty();
	}

	@Test
	void sg8ConPlanBasicoNoHayMovimientos() {
		plan("BASICO");
		confirmado("FACTURA", "F-1", item(queso, "5", "KG"));
		confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		assertThat(movimientos(queso)).isEmpty();
		assertThat(ver("/ingredientes")).bodyJson().isLenientlyEqualTo("""
				{"conStock": false, "insumos": [{"stock": null}]}""");
		esError(editarQueso(", \"stockActual\": 3"), 403, NegocioActivo.PLAN_AVANZADO);
		esError(ver("/ingredientes?bajo=true"), 403, NegocioActivo.PLAN_AVANZADO);
	}

	@Test
	void sg8AlBajarDePlanElStockSoloSeConsulta() {
		quesoBajo();
		plan("BASICO");
		assertThat(alertas()).containsExactly("t t Quedan 4 kg y el mínimo es 10 kg.");
		confirmado("FACTURA", "F-1", item(queso, "5", "KG"));
		assertThat(ver("/ingredientes")).bodyJson().isLenientlyEqualTo("""
				{"conStock": true, "insumos": [{"stock": {"cantidad": 4.000, "bajo": false}}]}""");
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).bodyJson().isLenientlyEqualTo("""
				{"minimo": null, "total": 1, "stock": {"cantidad": 4.000, "bajo": false}}""");
	}

	@Test
	void id5AnularDescuentaTambienEnElPlanBasico() {
		UUID id = confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		plan("BASICO");
		assertThat(anular(id)).hasStatus(204);
		stockEs(queso, "0");
	}

	@ParameterizedTest
	@CsvSource({ "REMITO, FACTURA, el remito", "FACTURA, REMITO, la factura" })
	void in4PreguntaSiLaMercaderiaYaEntro(String primero, String segundo, String nombre) {
		confirmado(primero, "A-1", item(queso, "5", "KG"));
		MvcTestResult r = confirmar(segundo, "B-1", mayorista, HOY, null, item(queso, "5", "KG"));
		esError(r, 409, "¿Esta mercadería ya entró con %s A-1 del %td/%<tm/%<tY?".formatted(nombre, HOY));
		assertThat(r).bodyJson().extractingPath("$.detalles[0]").isEqualTo("yaEntro");
		assertThat(jdbc.sql("select count(*) from public.comprobantes where negocio_id = :n")
			.param("n", resto)
			.query(Integer.class)
			.single()).isEqualTo(1);
		stockEs(queso, "5");
	}

	@Test
	void in4SiYaEntroActualizaPreciosYNoElStock() {
		confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		assertThat(confirmar("FACTURA", "F-1", mayorista, HOY, true, item(queso, "5", "KG"))).hasStatus(204);
		stockEs(queso, "5");
		assertThat(ver("/ingredientes")).bodyJson().extractingPath("$.insumos[0].precio").isEqualTo(20.0);
		assertThat(ver("/comprobantes/" + id("F-1") + "/detalle")).bodyJson().extractingPath("$.stock").asArray().isEmpty();
		assertThat(anular(id("F-1"))).hasStatus(204);
		stockEs(queso, "5");
	}

	@Test
	void in4SiEsOtraCompraSuma() {
		confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		assertThat(confirmar("FACTURA", "F-1", mayorista, HOY, false, item(queso, "5", "KG"))).hasStatus(204);
		stockEs(queso, "10");
	}

	@Test
	void in4LoQueNoEsLaMismaCompraNoSePregunta() {
		UUID anulado = confirmado("REMITO", "R-1", item(queso, "1", "KG"));
		assertThat(anular(anulado)).hasStatus(204);
		assertThat(confirmar("REMITO", "R-2", mayorista, HOY.minusDays(31), null, item(queso, "1", "KG"))).hasStatus(204);
		assertThat(confirmar("REMITO", "R-3", proveedor("Otro", "30-50000000-7"), HOY, null, item(queso, "1", "KG"))).hasStatus(204);
		confirmado("REMITO", "R-4", item(insumo("Sal", "KG"), "1", "KG"));
		// Decir que ya entró no cuenta si no hay con qué.
		assertThat(confirmar("FACTURA", "F-1", mayorista, HOY, true, item(queso, "1", "KG"))).hasStatus(204);
		stockEs(queso, "3");
		// Del mismo tipo tampoco se pregunta.
		confirmado("FACTURA", "F-2", item(queso, "1", "KG"));
		stockEs(queso, "4");
	}

	@Test
	void in4ATreintaDiasTodaviaPregunta() {
		assertThat(confirmar("REMITO", "R-1", mayorista, HOY.minusDays(30), null, item(queso, "1", "KG"))).hasStatus(204);
		assertThat(confirmar("FACTURA", "F-1", mayorista, HOY, null, item(queso, "1", "KG"))).hasStatus(409);
	}

	@Test
	void id5AnularLoYaUsadoDejaElStockEnNegativo() {
		UUID id = confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		jdbc.sql("update public.ingredientes set stock_actual = 3 where id = :id").param("id", queso).update();
		assertThat(anular(id)).hasStatus(204);
		assertThat(movimientos(queso)).contains("REVERSION_COMPRA -5 -2");
		assertThat(ver("/ingredientes")).bodyJson().extractingPath("$.insumos[0].stock.cantidad").isEqualTo(-2.0);
	}

	@Test
	void id5DosAnulacionesALaVezDescuentanUnaSolaVez() {
		UUID id = confirmado("REMITO", "R-1", item(queso, "5", "KG"));
		List<CompletableFuture<Integer>> pedidos = IntStream.range(0, 2)
			.mapToObj(i -> CompletableFuture.supplyAsync(() -> anular(id).getResponse().getStatus()))
			.toList();
		assertThat(pedidos.stream().map(CompletableFuture::join)).containsExactlyInAnyOrder(204, 409);
		stockEs(queso, "0");
	}

	/** El stock siempre es la suma de sus movimientos, aunque se confirme y se anule a la vez (RNF-12). */
	@Test
	void rnf12ElStockEsLaSumaDeSusMovimientos() {
		UUID sal = insumo("Sal", "KG");
		List<UUID> anulables = IntStream.range(0, 4)
			.mapToObj(i -> confirmado("REMITO", "R-" + i, item(queso, "1.255", "KG"), item(sal, "2", "KG")))
			.toList();
		Stream<CompletableFuture<Integer>> anulaciones = anulables.stream()
			.map(id -> CompletableFuture.supplyAsync(() -> anular(id).getResponse().getStatus()));
		Stream<CompletableFuture<Integer>> compras = IntStream.range(0, 4)
			.mapToObj(i -> CompletableFuture.supplyAsync(() -> confirmar("REMITO", "N-" + i, mayorista, HOY, null,
					item(sal, "3", "KG"), item(queso, "700", "G"))
				.getResponse()
				.getStatus()));
		List<CompletableFuture<Integer>> todos = Stream.concat(anulaciones, compras).toList();
		assertThat(todos.stream().map(CompletableFuture::join)).containsOnly(204);
		stockEs(queso, "2.8");
		stockEs(sal, "12");
		assertThat(jdbc.sql("""
				select count(*) from public.ingredientes i where i.negocio_id = :n and (
				    i.stock_actual <> (select sum(cantidad) from public.movimientos_stock where ingrediente_id = i.id)
				    or i.stock_actual <> (select stock_resultante from public.movimientos_stock
				        where ingrediente_id = i.id order by fecha desc, id desc limit 1))""")
			.param("n", resto)
			.query(Integer.class)
			.single()).isZero();
	}

	@ParameterizedTest
	@CsvSource({ "10, 0", "9.999, 1" })
	void an1AvisaDebajoDelMinimo(String stock, int cuantas) {
		assertThat(editarQueso(", \"stockMinimo\": 10, \"stockActual\": " + stock)).hasStatus(204);
		assertThat(alertas()).hasSize(cuantas);
		assertThat(ver("/ingredientes?bajo=true")).bodyJson().extractingPath("$.total").isEqualTo(cuantas);
	}

	@Test
	void an1UnaSolaAlertaQueSeActualizaYSeResuelve() {
		quesoBajo();
		assertThat(alertas()).containsExactly("f f Quedan 4 kg y el mínimo es 10 kg.");
		assertThat(pedir(HttpMethod.POST, "/alertas/leidas", "")).hasStatus2xxSuccessful();
		confirmado("REMITO", "R-1", item(queso, "1", "KG"));
		assertThat(alertas()).containsExactly("f t Quedan 5 kg y el mínimo es 10 kg.");
		UUID id = confirmado("REMITO", "R-2", item(queso, "5", "KG"));
		assertThat(alertas()).containsExactly("t t Quedan 5 kg y el mínimo es 10 kg.");
		assertThat(anular(id)).hasStatus(204);
		assertThat(alertas()).hasSize(2).last().isEqualTo("f f Quedan 5 kg y el mínimo es 10 kg.");
	}

	@ParameterizedTest
	@ValueSource(strings = { "", ", \"stockMinimo\": 4" })
	void an1SeResuelveAlCambiarElMinimo(String datos) {
		quesoBajo();
		assertThat(editarQueso(datos)).hasStatus(204);
		assertThat(alertas()).singleElement().asString().startsWith("t t");
	}

	@Test
	void an1SubirElMinimoTambienAvisa() {
		inicial("4");
		assertThat(alertas()).isEmpty();
		assertThat(editarQueso(", \"stockMinimo\": 10")).hasStatus(204);
		assertThat(alertas()).hasSize(1);
	}

	@Test
	void an1SinRegistrarNoAvisa() {
		assertThat(editarQueso(", \"stockMinimo\": 10")).hasStatus(204);
		assertThat(alertas()).isEmpty();
		assertThat(ver("/ingredientes?bajo=true")).bodyJson().extractingPath("$.total").isEqualTo(0);
	}

	@Test
	void an4ConElAvisoDesactivado() {
		String configuracion = "{\"umbral\": 5, \"precio\": true, \"margen\": true, \"resumen\": true%s}";
		assertThat(pedir(HttpMethod.PUT, "/alertas/configuracion", configuracion.formatted(", \"stock\": false")))
			.hasStatus(204);
		quesoBajo();
		assertThat(alertas()).isEmpty();
		// Sin el dato, o en el plan básico, conserva su valor.
		assertThat(pedir(HttpMethod.PUT, "/alertas/configuracion", configuracion.formatted(""))).hasStatus(204);
		plan("BASICO");
		assertThat(pedir(HttpMethod.PUT, "/alertas/configuracion", configuracion.formatted(", \"stock\": true")))
			.hasStatus(204);
		assertThat(ver("/alertas/configuracion")).bodyJson().extractingPath("$.stock").isEqualTo(false);
	}

	@Test
	void cp11ElCocineroVeCantidadesSinCompras() {
		quesoBajo();
		confirmado("FACTURA", "F-1", item(queso, "5", "KG"));
		rol("COCINERO");
		assertThat(ver("/ingredientes")).bodyText().contains("\"cantidad\":9.000").doesNotContain("precio");
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).hasStatusOk()
			.bodyText()
			.contains("ENTRADA_COMPRA")
			.doesNotContain("F-1", "Mayorista");
		assertThat(ver("/alertas")).bodyText().doesNotContain("STOCK_BAJO");
		assertThat(editarQueso("")).hasStatus(403);
	}

	@Test
	void cp12MovimientosDeOtroNegocio() {
		UUID otro = negocios.crearConDueno(ana,
				new NuevoNegocio("Otro", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
		inicial("5");
		resto = otro;
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).hasStatus(404);
	}

	@Test
	void rnf12PaginaDeMovimientos() {
		IntStream.range(0, 11).forEach(i -> confirmado("REMITO", "R-" + i, item(queso, "1", "KG")));
		assertThat(ver("/ingredientes/" + queso + "/movimientos?pagina=2")).bodyJson().isLenientlyEqualTo("""
				{"total": 11, "movimientos": [{"resultante": 1.000}]}""");
		assertThat(ver("/ingredientes/" + queso + "/movimientos?pagina=0")).hasStatus(400);
	}

}
