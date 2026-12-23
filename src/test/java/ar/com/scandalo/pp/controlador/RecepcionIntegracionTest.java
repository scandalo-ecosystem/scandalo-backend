package ar.com.scandalo.pp.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;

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
import ar.com.scandalo.pp.servicio.ServicioRecepcion;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Recibir pedidos con el comprobante de la mercadería (CU-16, PP-5, SG-8, CP-11, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RecepcionIntegracionTest {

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

	private UUID sur;

	private UUID queso;

	private UUID ricota;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
		sur = proveedor("Lácteos del Sur", "30-71234567-1");
		queso = insumo("Queso");
		ricota = insumo("Ricota");
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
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

	private UUID insumo(String nombre) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				values (:n, :nombre, 'KG', 100) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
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

	private static <T> T leer(MvcTestResult r, String camino) {
		return JsonPath.read(new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), camino);
	}

	/** Borrador con 12 kg de queso y 3 kg de ricota. */
	private UUID borrador() {
		MvcTestResult r = pedir(HttpMethod.POST, "/pedidos", """
				{"proveedorId": "%s", "items": [{"ingredienteId": "%s", "cantidad": 12},
				 {"ingredienteId": "%s", "cantidad": 3}]}""".formatted(sur, queso, ricota));
		assertThat(r).hasStatus(201);
		return UUID.fromString(leer(r, "$.id"));
	}

	/** Enviado por WhatsApp hace tantos días. */
	private UUID enviado(int dias) {
		UUID id = borrador();
		jdbc.sql("""
				update public.pedidos_proveedor set estado = 'ENVIADO', canal_envio = 'WHATSAPP',
				    fecha_envio = now() - make_interval(days => :dias) where id = :id""")
			.param("dias", dias)
			.param("id", id)
			.update();
		return id;
	}

	private static String item(UUID insumo, Object cantidad, String unidad) {
		return """
				{"descripcion": "Renglón", "cantidad": %s, "unidad": "%s", "precio": 100, "subtotal": 100,
				 "dudoso": false, "excluido": false, "ingredienteId": "%s"}""".formatted(cantidad, unidad, insumo);
	}

	private String datos(String tipo, String numero, UUID pedido, Boolean yaEntro, String... items) {
		return """
				{"tipo": "%s", "proveedorId": "%s", "numero": "%s", "fecha": "%s", "total": 1000, "yaEntro": %s,
				 "pedidoId": %s, "items": [%s]}""".formatted(tipo, sur, numero, HOY, yaEntro,
				pedido == null ? null : "\"" + pedido + "\"", String.join(",", items));
	}

	private MvcTestResult confirmar(String datos) {
		return pedir(HttpMethod.POST, "/comprobantes/manuales/confirmar", datos);
	}

	private UUID guardar(String datos) {
		MvcTestResult r = pedir(HttpMethod.POST, "/comprobantes/manuales", datos);
		assertThat(r).hasStatus(201);
		return UUID.fromString(leer(r, "$.id"));
	}

	private MvcTestResult confirmar(UUID comprobante, String datos) {
		return pedir(HttpMethod.POST, "/comprobantes/" + comprobante + "/confirmar", datos);
	}

	/** «nombre pedido recibido diferencia» de cada insumo. */
	private List<String> recibido(UUID pedido) {
		List<Map<String, Object>> insumos = leer(ver("/pedidos/" + pedido), "$.insumos");
		return insumos.stream()
			.map(i -> i.get("nombre") + " " + numero(i.get("cantidad")) + " " + numero(i.get("recibida")) + " "
					+ numero(i.get("diferencia")))
			.toList();
	}

	private static String numero(Object n) {
		return n == null ? "-" : new BigDecimal(n.toString()).stripTrailingZeros().toPlainString();
	}

	private String estado(UUID pedido) {
		return leer(ver("/pedidos/" + pedido), "$.estado");
	}

	private String stock(UUID insumo) {
		return numero(jdbc.sql("select stock_actual from public.ingredientes where id = :id")
			.param("id", insumo)
			.query(BigDecimal.class)
			.single());
	}

	private int comprobantes() {
		return jdbc.sql("select count(*) from public.comprobantes where negocio_id = :n")
			.param("n", resto)
			.query(Integer.class)
			.single();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	@Test
	void ofreceLosEnviadosQueNoLlegaron() {
		UUID viejo = enviado(29);
		UUID nuevo = enviado(2);
		enviado(31);
		borrador();
		MvcTestResult r = ver("/pedidos/pendientes?proveedorId=" + sur);
		assertThat(JsonPath.<List<String>>read(new String(r.getResponse().getContentAsByteArray()), "$[*].id"))
			.containsExactly(nuevo.toString(), viejo.toString());
		assertThat(r).bodyJson().extractingPath("$[0].total").isEqualTo(1500.0);
		assertThat(r).bodyJson()
			.extractingPath("$[0].insumos")
			.asArray()
			.containsExactlyInAnyOrder(queso.toString(), ricota.toString());
	}

	@ParameterizedTest
	@ValueSource(strings = { "REMITO", "FACTURA" })
	void recibeConDiferencias(String tipo) {
		UUID pedido = enviado(1);
		UUID crema = insumo("Crema");
		// Dos renglones del mismo insumo, uno en otra unidad, y dos fuera del pedido; el excluido no cuenta.
		String excluido = item(ricota, 5, "KG").replace("\"excluido\": false", "\"excluido\": true");
		assertThat(confirmar(datos(tipo, "A-1", pedido, null, item(queso, "8.5", "KG"), item(queso, 1500, "G"),
				item(crema, 500, "G"), item(crema, 1, "KG"), excluido))).hasStatus(204);
		assertThat(recibido(pedido)).containsExactly("Queso 12 10 -2", "Ricota 3 0 -3");
		assertThat(stock(queso)).isEqualTo("10");
		MvcTestResult r = ver("/pedidos/" + pedido);
		assertThat(r).bodyJson()
			.isLenientlyEqualTo("""
					{"estado": "COMPLETADO", "canal": "WHATSAPP", "comprobante": {"tipo": "%s", "numero": "A-1"},
					 "agregados": [{"nombre": "Crema", "unidad": "KG", "cantidad": 1.5}]}""".formatted(tipo));
		assertThat(r).bodyJson().extractingPath("$.recibido").isNotNull();
		String comprobante = leer(r, "$.comprobante.id");
		assertThat(ver("/comprobantes/" + comprobante + "/detalle")).bodyJson()
			.extractingPath("$.pedido.id")
			.isEqualTo(pedido.toString());
		assertThat(ver("/pedidos/pendientes?proveedorId=" + sur)).bodyJson().extractingPath("$").asArray().isEmpty();
	}

	@Test
	void vinoDeMas() {
		UUID pedido = enviado(1);
		assertThat(confirmar(datos("REMITO", "1", pedido, null, item(queso, 14, "KG"), item(ricota, 3, "KG"))))
			.hasStatus(204);
		assertThat(recibido(pedido)).containsExactly("Queso 12 14 2", "Ricota 3 3 0");
	}

	@Test
	void sinRecibirNoHayDiferencias() {
		UUID pedido = enviado(1);
		assertThat(recibido(pedido)).containsExactly("Queso 12 - -", "Ricota 3 - -");
		assertThat(confirmar(datos("REMITO", "1", null, null, item(queso, 12, "KG")))).hasStatus(204);
		assertThat(estado(pedido)).isEqualTo("ENVIADO");
	}

	@Test
	void elVinculoSeGuardaConElBorrador() {
		UUID pedido = enviado(1);
		UUID comprobante = guardar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG")));
		assertThat(ver("/comprobantes/" + comprobante)).bodyJson()
			.extractingPath("$.pedidoId")
			.isEqualTo(pedido.toString());
		assertThat(estado(pedido)).isEqualTo("ENVIADO");
		assertThat(pedir(HttpMethod.PUT, "/comprobantes/" + comprobante,
				datos("REMITO", "1", null, null, item(queso, 12, "KG")))).hasStatus(204);
		assertThat(ver("/comprobantes/" + comprobante)).bodyJson().extractingPath("$.pedidoId").isNull();
	}

	@Test
	void unPedidoQueYaNoEsperaNoGuardaNada() {
		UUID pedido = enviado(1);
		assertThat(confirmar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG")))).hasStatus(204);
		esError(confirmar(datos("REMITO", "2", pedido, null, item(queso, 1, "KG"))), 409,
				ServicioRecepcion.YA_NO_ESPERA);
		assertThat(comprobantes()).isEqualTo(1);
		assertThat(stock(queso)).isEqualTo("12");

		UUID otro = enviado(1);
		assertThat(pedir(HttpMethod.POST, "/pedidos/" + otro + "/reabrir", "")).hasStatus(204);
		esError(confirmar(datos("REMITO", "2", otro, null, item(queso, 1, "KG"))), 409, ServicioRecepcion.YA_NO_ESPERA);
	}

	@Test
	void laMercaderiaQueYaEntroCompletaElPedidoSinSumarStock() {
		assertThat(confirmar(datos("REMITO", "1", null, null, item(queso, 12, "KG")))).hasStatus(204);
		UUID pedido = enviado(1);
		assertThat(confirmar(datos("FACTURA", "1", pedido, true, item(queso, 12, "KG"), item(ricota, 3, "KG"))))
			.hasStatus(204);
		assertThat(recibido(pedido)).containsExactly("Queso 12 12 0", "Ricota 3 3 0");
		assertThat(stock(queso)).isEqualTo("12");
	}

	@ParameterizedTest
	@ValueSource(strings = { "AVANZADO", "BASICO" })
	void anularLoDevuelveAEnviado(String plan) {
		UUID pedido = enviado(1);
		UUID comprobante = guardar(datos("FACTURA", "1", pedido, null, item(queso, 10, "KG")));
		assertThat(confirmar(comprobante, datos("FACTURA", "1", pedido, null, item(queso, 10, "KG")))).hasStatus(204);
		plan(plan);
		assertThat(pedir(HttpMethod.POST, "/comprobantes/" + comprobante + "/anular", "")).hasStatus(204);
		assertThat(ver("/pedidos/" + pedido)).bodyJson()
			.isLenientlyEqualTo("{\"estado\": \"ENVIADO\", \"recibido\": null, \"comprobante\": null, \"agregados\": []}");
		assertThat(recibido(pedido)).containsExactly("Queso 12 - -", "Ricota 3 - -");
		assertThat(ver("/comprobantes/" + comprobante + "/detalle")).bodyJson().extractingPath("$.pedido").isNull();
		plan("AVANZADO");
		assertThat(confirmar(datos("REMITO", "9", pedido, null, item(queso, 12, "KG")))).hasStatus(204);
		assertThat(ver("/pedidos/" + pedido)).bodyJson().extractingPath("$.comprobante.numero").isEqualTo("9");
	}

	private void plan(String plan) {
		jdbc.sql("update public.negocios set plan = :p where id = :n").param("p", plan).param("n", resto).update();
	}

	@Test
	void anularOtroComprobanteNoLoToca() {
		UUID pedido = enviado(1);
		UUID suelto = guardar(datos("REMITO", "1", null, null, item(queso, 1, "KG")));
		confirmar(suelto, datos("REMITO", "1", null, null, item(queso, 1, "KG")));
		assertThat(confirmar(datos("REMITO", "2", pedido, null, item(queso, 12, "KG")))).hasStatus(204);
		assertThat(pedir(HttpMethod.POST, "/comprobantes/" + suelto + "/anular", "")).hasStatus(204);
		assertThat(estado(pedido)).isEqualTo("COMPLETADO");
	}

	@Test
	void unPedidoReabiertoSePuedeEliminarAunqueUnComprobanteLoNombre() {
		UUID pedido = enviado(1);
		UUID comprobante = guardar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG")));
		assertThat(pedir(HttpMethod.POST, "/pedidos/" + pedido + "/reabrir", "")).hasStatus(204);
		assertThat(pedir(HttpMethod.DELETE, "/pedidos/" + pedido, "")).hasStatus(204);
		assertThat(ver("/comprobantes/" + comprobante)).bodyJson().extractingPath("$.pedidoId").isNull();
	}

	@Test
	void dosConfirmacionesALaVezLoRecibenUnaSolaVez() {
		UUID pedido = enviado(1);
		List<Integer> estados = aLaVez(() -> confirmar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG"))),
				() -> confirmar(datos("REMITO", "2", pedido, null, item(queso, 12, "KG"))),
				() -> confirmar(datos("REMITO", "3", pedido, null, item(queso, 12, "KG"))));
		assertThat(estados).containsExactly(204, 409, 409);
		assertThat(comprobantes()).isEqualTo(1);
		assertThat(stock(queso)).isEqualTo("12");
	}

	@Test
	void recibirYReabrirALaVez() {
		UUID pedido = enviado(1);
		assertThat(aLaVez(() -> confirmar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG"))),
				() -> pedir(HttpMethod.POST, "/pedidos/" + pedido + "/reabrir", ""))).containsExactly(204, 409);
		assertThat(estado(pedido)).isEqualTo(comprobantes() == 1 ? "COMPLETADO" : "BORRADOR");
	}

	@SafeVarargs
	private static List<Integer> aLaVez(java.util.function.Supplier<MvcTestResult>... pedidos) {
		return Stream.of(pedidos)
			.map(p -> CompletableFuture.supplyAsync(() -> p.get().getResponse().getStatus()))
			.toList()
			.stream()
			.map(CompletableFuture::join)
			.sorted()
			.toList();
	}

	@Test
	void elAvisoDeSinRecibirDuraTreintaDias() {
		enviado(31);
		String sugerir = "{\"proveedorId\": \"" + sur + "\"}";
		assertThat(pedir(HttpMethod.POST, "/pedidos/sugerido", sugerir)).bodyJson()
			.extractingPath("$.sinRecibir")
			.isNull();
		enviado(29);
		assertThat(pedir(HttpMethod.POST, "/pedidos/sugerido", sugerir)).bodyJson()
			.extractingPath("$.sinRecibir")
			.isNotNull();
	}

	@Test
	void cp113PlanBasico() {
		UUID pedido = enviado(1);
		plan("BASICO");
		esError(ver("/pedidos/pendientes?proveedorId=" + sur), 403, NegocioActivo.PLAN_AVANZADO);
		String conPedido = datos("REMITO", "1", pedido, null, item(queso, 12, "KG"));
		esError(confirmar(conPedido), 403, NegocioActivo.PLAN_AVANZADO);
		esError(pedir(HttpMethod.POST, "/comprobantes/manuales", conPedido), 403, NegocioActivo.PLAN_AVANZADO);
		assertThat(confirmar(datos("REMITO", "1", null, null, item(queso, 12, "KG")))).hasStatus(204);
		assertThat(estado(pedido)).isEqualTo("ENVIADO");
	}

	@ParameterizedTest
	@CsvSource({ "ENCARGADO, 200, 204", "COCINERO, 403, 403" })
	void cp11PorRol(String rol, int ver, int confirmar) {
		UUID pedido = enviado(1);
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
		assertThat(ver("/pedidos/pendientes?proveedorId=" + sur)).hasStatus(ver);
		assertThat(confirmar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG")))).hasStatus(confirmar);
	}

	@Test
	void cp12OtroProveedorUOtroNegocio() {
		UUID pedido = enviado(1);
		UUID propio = sur;
		sur = proveedor("Otro", "20-12345678-6");
		assertThat(confirmar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG")))).hasStatus(404);

		resto = negocio();
		assertThat(ver("/pedidos/pendientes?proveedorId=" + propio)).hasStatus(404);
		sur = proveedor("Propio", "30-71234567-1");
		queso = insumo("Queso");
		assertThat(confirmar(datos("REMITO", "1", pedido, null, item(queso, 12, "KG")))).hasStatus(404);
		assertThat(comprobantes()).isZero();
	}

}
