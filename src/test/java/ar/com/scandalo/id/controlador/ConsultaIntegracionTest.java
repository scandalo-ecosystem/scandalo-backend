package ar.com.scandalo.id.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import ar.com.scandalo.id.servicio.ServicioComprobantes;
import ar.com.scandalo.id.servicio.ServicioConsulta;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Detalle, anulación, filtros y gasto del mes, con PostgreSQL (CU-12, ID-5, RNF-12, CP-06, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ConsultaIntegracionTest {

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

	private UUID central;

	private UUID harina;

	private UUID sal;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
		central = proveedor("Mayorista Central", "30-71234567-1");
		harina = insumo("Harina 000", "DESPENSA");
		sal = insumo("Sal", "OTROS");
		ajustar(harina, "960");
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
	}

	private UUID proveedor(String razon, String cuit) {
		return jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit) values (:n, :r, :c) returning id""")
			.param("n", resto)
			.param("r", razon)
			.param("c", cuit)
			.query(UUID.class)
			.single();
	}

	private UUID insumo(String nombre, String categoria) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, categoria, unidad_medida)
				values (:n, :nombre, :c, 'KG') returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("c", categoria)
			.query(UUID.class)
			.single();
	}

	private MvcTestResult pedir(HttpMethod metodo, String camino, String cuerpo) {
		var pedido = mvc.method(metodo)
			.uri(camino)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString());
		return cuerpo == null ? pedido.exchange()
				: pedido.contentType(MediaType.APPLICATION_JSON).content(cuerpo).exchange();
	}

	private MvcTestResult ver(String camino) {
		return pedir(HttpMethod.GET, "/comprobantes" + camino, null);
	}

	private MvcTestResult anular(UUID id) {
		return pedir(HttpMethod.POST, "/comprobantes/" + id + "/anular", null);
	}

	private void ajustar(UUID insumo, String precio) {
		jdbc.sql("""
				with a as (update public.ingredientes set costo_unitario_actual = :p where id = :i returning id)
				insert into public.historial_precios (ingrediente_id, precio_unitario, origen, usuario_id, fecha_registro)
				select id, :p, 'AJUSTE_MANUAL', :u, clock_timestamp() from a""")
			.param("i", insumo)
			.param("p", new BigDecimal(precio))
			.param("u", ana)
			.update();
	}

	private static String item(UUID insumo, String precio, boolean excluido) {
		return """
				{"descripcion": "Renglón", "cantidad": 1, "unidad": "KG", "precio": %s, "subtotal": %s,
				 "dudoso": false, "excluido": %s, "ingredienteId": %s}""".formatted(precio, precio, excluido,
				insumo == null ? null : "\"" + insumo + "\"");
	}

	private UUID confirmar(String tipo, String numero, LocalDate fecha, String... items) {
		assertThat(pedir(HttpMethod.POST, "/comprobantes/manuales/confirmar", """
				{"tipo": "%s", "proveedorId": "%s", "numero": "%s", "fecha": "%s", "total": 1000, "items": [%s]}"""
			.formatted(tipo, central, numero, fecha, String.join(",", items)))).hasStatus(204);
		return jdbc.sql("""
				select id from public.comprobantes where negocio_id = :n and numero_comprobante = :num
				and estado = 'CONFIRMADO' and tipo = :t""")
			.param("n", resto)
			.param("num", numero)
			.param("t", tipo)
			.query(UUID.class)
			.single();
	}

	private UUID factura(String numero, String precioHarina) {
		return confirmar("FACTURA", numero, HOY, item(harina, precioHarina, false));
	}

	private void precioEs(UUID insumo, String esperado) {
		assertThat(jdbc.sql("select costo_unitario_actual from public.ingredientes where id = :id")
			.param("id", insumo)
			.query(BigDecimal.class)
			.single()).isEqualByComparingTo(esperado);
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	@Test
	void cp061AnularDevuelveCadaInsumoASuCostoAnterior() {
		UUID id = confirmar("FACTURA", "MM-002154", HOY, item(harina, "980", false), item(sal, "1780", false));
		precioEs(harina, "980");
		assertThat(ver("/" + id + "/detalle")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"estado": "CONFIRMADO", "tipo": "FACTURA", "origen": "MANUAL", "proveedor": "Mayorista Central",
				 "cuit": "30-71234567-1", "numero": "MM-002154", "fecha": "%s", "total": 1000.00,
				 "confirmado": {"nombre": "Ana"}, "anulado": null,
				 "items": [{"insumo": "Harina 000", "cantidad": 1.000, "subtotal": 980.00}, {"insumo": "Sal"}],
				 "precios": [{"insumo": "Harina 000", "unidad": "KG", "registrado": 980.00, "vigente": 980.00,
				   "alAnular": 960.00}, {"insumo": "Sal", "vigente": 1780.00, "alAnular": null}]}""".formatted(HOY));

		assertThat(anular(id)).hasStatus(204);
		precioEs(harina, "960");
		precioEs(sal, "0");
		// Nada se borra: el detalle conserva los ítems, los precios que había dejado y quién lo anuló (RNF-12).
		assertThat(ver("/" + id + "/detalle")).bodyJson().isLenientlyEqualTo("""
				{"estado": "ANULADO", "confirmado": {"nombre": "Ana"}, "anulado": {"nombre": "Ana"},
				 "items": [{"insumo": "Harina 000"}, {"insumo": "Sal"}],
				 "precios": [{"registrado": 980.00, "vigente": 960.00, "alAnular": 960.00},
				   {"registrado": 1780.00, "vigente": null, "alAnular": null}]}""");
		assertThat(jdbc.sql("select count(*) from public.historial_precios where comprobante_id = :id and anulado")
			.param("id", id)
			.query(Integer.class)
			.single()).isEqualTo(2);
		assertThat(ver("?estado=ANULADO")).bodyJson().extractingPath("$.encontrados").isEqualTo(1);
	}

	@Test
	void id5UnPrecioPosteriorNoSeToca() {
		UUID id = factura("1", "980");
		ajustar(harina, "1000");
		assertThat(ver("/" + id + "/detalle")).bodyJson().isLenientlyEqualTo("""
				{"precios": [{"registrado": 980.00, "vigente": 1000.00, "alAnular": 1000.00}]}""");
		assertThat(anular(id)).hasStatus(204);
		precioEs(harina, "1000");
	}

	@Test
	void id5UnaFacturaPosteriorConElMismoPrecioTampocoVuelveAtras() {
		UUID primera = factura("1", "980");
		factura("2", "980");
		assertThat(anular(primera)).hasStatus(204);
		precioEs(harina, "980");
	}

	@Test
	void id5AnularVariasEnCualquierOrdenVuelveAlUltimoPrecioValido() {
		UUID a = factura("1", "970");
		UUID b = factura("2", "980");
		UUID c = factura("3", "990");
		assertThat(anular(b)).hasStatus(204);
		precioEs(harina, "990");
		assertThat(anular(c)).hasStatus(204);
		precioEs(harina, "970");
		assertThat(anular(a)).hasStatus(204);
		precioEs(harina, "960");
	}

	@Test
	void id5AnularUnRemitoNoCambiaPrecios() {
		UUID id = confirmar("REMITO", "R-1", HOY, item(harina, "500", false));
		assertThat(anular(id)).hasStatus(204);
		precioEs(harina, "960");
	}

	@Test
	void id5SoloSeAnulaUnConfirmadoYUnaSolaVez() {
		UUID id = factura("1", "980");
		List<Integer> estados = Stream.generate(() -> CompletableFuture.supplyAsync(() -> anular(id)))
			.limit(3)
			.toList()
			.stream()
			.map(f -> f.join().getResponse().getStatus())
			.sorted()
			.toList();
		assertThat(estados).containsExactly(204, 409, 409);
		precioEs(harina, "960");
		esError(anular(id), 409, ServicioConsulta.NO_SE_ANULA);
		UUID borrador = porRevisar(resto);
		esError(anular(borrador), 409, ServicioConsulta.NO_SE_ANULA);
		esError(ver("/" + borrador + "/detalle"), 409, ServicioConsulta.SIN_CONFIRMAR);
	}

	@Test
	void id5AnularYConfirmarALaVezNoSeTraban() {
		List<UUID> ids = Stream.iterate(0, i -> i < 6, i -> i + 1)
			.map(i -> confirmar("FACTURA", "N-" + i, HOY, item(harina, "98" + i, false), item(sal, "10" + i, false)))
			.toList();
		List<CompletableFuture<Integer>> pedidos = Stream.concat(
				ids.stream().map(id -> CompletableFuture.supplyAsync(() -> anular(id).getResponse().getStatus())),
				Stream.of(7, 8, 9).map(i -> CompletableFuture.supplyAsync(() -> {
					confirmar("FACTURA", "N-" + i, HOY, item(sal, "2000", false), item(harina, "2000", false));
					return 204;
				})))
			.toList();
		assertThat(pedidos).allSatisfy(p -> assertThat(p.join()).isEqualTo(204));
		precioEs(harina, "2000");
		precioEs(sal, "2000");
	}

	@Test
	void id5LaAnuladaSePuedeVolverACargar() {
		assertThat(anular(factura("MM-002154", "980"))).hasStatus(204);
		factura("MM-002154", "985");
		precioEs(harina, "985");
	}

	private UUID porRevisar(UUID negocio) {
		return jdbc.sql("""
				insert into public.comprobantes (negocio_id, tipo, estado, origen)
				values (:n, 'FACTURA', 'POR_REVISAR', 'MANUAL') returning id""").param("n", negocio).query(UUID.class)
			.single();
	}

	@Test
	void cp121OtroNegocioYCocinero() {
		UUID id = factura("1", "980");
		UUID propio = resto;
		resto = negocio();
		assertThat(ver("/" + id + "/detalle")).hasStatus(404);
		assertThat(anular(id)).hasStatus(404);
		assertThat(ver("/proveedores")).bodyJson().extractingPath("$").asArray().isEmpty();
		assertThat(ver("/gasto")).bodyJson().extractingPath("$.partes").asArray().isEmpty();
		assertThat(ver("?proveedorId=" + central)).bodyJson().extractingPath("$.encontrados").isEqualTo(0);

		resto = propio;
		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n").param("n", resto).update();
		assertThat(anular(id)).hasStatus(403);
		for (String camino : List.of("/" + id + "/detalle", "/gasto", "/proveedores")) {
			assertThat(ver(camino)).hasStatus(403);
		}
		precioEs(harina, "980");
	}

	@Test
	void id5FiltrosPorFechaYProveedor() {
		confirmar("FACTURA", "DIC", LocalDate.of(2025, 12, 31), item(harina, "1", false));
		confirmar("FACTURA", "PRIMERO", LocalDate.of(2026, 1, 1), item(harina, "1", false));
		confirmar("FACTURA", "ULTIMO", LocalDate.of(2026, 1, 31), item(harina, "1", false));
		confirmar("FACTURA", "FEB", LocalDate.of(2026, 2, 1), item(harina, "1", false));
		UUID sur = proveedor("almacén Sur", "30-50001091-2");
		proveedor("Sin comprobantes", "30-22345678-2");
		UUID deCentral = central;
		central = sur;
		confirmar("FACTURA", "SUR", LocalDate.of(2026, 1, 15), item(harina, "1", false));
		porRevisar(resto);
		jdbc.sql("update public.proveedores set activo = false where id = :p").param("p", sur).update();

		String enero = "?desde=2026-01-01&hasta=2026-01-31";
		assertThat(ver(enero)).bodyJson().extractingPath("$.encontrados").isEqualTo(3);
		assertThat(ver(enero + "&proveedorId=" + deCentral)).bodyJson().isLenientlyEqualTo("""
				{"encontrados": 2, "comprobantes": [{"numero": "ULTIMO"}, {"numero": "PRIMERO"}]}""");
		assertThat(ver(enero + "&estado=ANULADO")).bodyJson().extractingPath("$.encontrados").isEqualTo(0);
		assertThat(ver("?desde=2026-02-01")).bodyJson().extractingPath("$.encontrados").isEqualTo(1);
		assertThat(ver("?hasta=2025-12-31")).bodyJson().extractingPath("$.encontrados").isEqualTo(1);
		assertThat(ver("")).bodyJson().extractingPath("$.encontrados").isEqualTo(6);
		esError(ver("?desde=2026-02-01&hasta=2026-01-31"), 400, ServicioComprobantes.FECHAS_AL_REVES);
		assertThat(ver("?desde=ayer")).hasStatus(400);
		assertThat(ver("/proveedores")).bodyJson().isLenientlyEqualTo("""
				[{"razonSocial": "almacén Sur"}, {"razonSocial": "Mayorista Central"}]""");
	}

	@Test
	void id5GastoDelMesPorCategoria() {
		UUID leche = insumo("Leche", "LACTEOS");
		LocalDate mes = HOY.withDayOfMonth(1);
		UUID uno = confirmar("FACTURA", "1", mes, item(harina, "600", false), item(leche, "300", false),
				item(sal, "100", false), item(sal, "50", true), item(null, "70", true));
		jdbc.sql("update public.comprobantes set monto_total = 1250 where id = :id").param("id", uno).update();
		confirmar("REMITO", "2", mes, item(harina, "999", false));
		confirmar("FACTURA", "3", mes.minusDays(1), item(harina, "999", false));
		assertThat(anular(confirmar("FACTURA", "4", mes, item(leche, "999", false)))).hasStatus(204);

		assertThat(ver("/gasto")).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				{"total": 1250.00, "partes": [{"categoria": "DESPENSA", "monto": 600.00, "porcentaje": 48},
				 {"categoria": "LACTEOS", "monto": 300.00, "porcentaje": 24},
				 {"categoria": "OTROS", "monto": 100.00, "porcentaje": 8}],
				 "otrosConceptos": 250.00, "porcentajeOtrosConceptos": 20}""");
	}

}
