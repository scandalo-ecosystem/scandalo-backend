package ar.com.scandalo.id.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.time.Instant;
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
import ar.com.scandalo.id.servicio.ServicioRevision;
import ar.com.scandalo.in.servicio.ServicioCostos;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Revisar, cargar a mano, guardar borrador y confirmar, con PostgreSQL (CU-10, CU-11, ID-4, ID-3, IN-2, IN-7, PP-2, CP-05, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RevisionIntegracionTest {

	private static final String CUIT = "30-71234567-1";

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

	private UUID aceite;

	private UUID arroz;

	private UUID sal;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
		central = proveedor(resto, true);
		harina = insumo(resto, "Harina 000", "KG", 960);
		aceite = insumo(resto, "Aceite de oliva", "L", 0);
		arroz = insumo(resto, "Arroz", "KG", 1320);
		sal = insumo(resto, "Sal", "KG", 0);
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
	}

	private UUID proveedor(UUID negocio, boolean activo) {
		return jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit, activo)
				values (:n, 'Mayorista Central', :c, :a) returning id""")
			.param("n", negocio)
			.param("c", CUIT)
			.param("a", activo)
			.query(UUID.class)
			.single();
	}

	private UUID insumo(UUID negocio, String nombre, String unidad, int precio) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				values (:n, :nombre, :u, :p) returning id""")
			.param("n", negocio)
			.param("nombre", nombre)
			.param("u", unidad)
			.param("p", precio)
			.query(UUID.class)
			.single();
	}

	/** Un comprobante como lo deja el servicio OCR, con un renglón dudoso. */
	private UUID leido(UUID negocio, UUID proveedor, String numero) {
		UUID tarea = jdbc.sql("""
				insert into public.tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo, estado, resultado)
				values (:n, :u, 'COMPROBANTE', 'x/a.jpg', 'TERMINADA', cast(:r as jsonb)) returning id""")
			.param("n", negocio)
			.param("u", ana)
			.param("r", """
					{"proveedor": "MAYORISTA CENTRAL", "cuit": "%s", "impuestos": "100.50", "dudas": ["fecha", "total"]}"""
				.formatted(CUIT))
			.query(UUID.class)
			.single();
		UUID id = jdbc.sql("""
				insert into public.comprobantes (negocio_id, proveedor_id, tarea_ocr_id, tipo, numero_comprobante,
				    fecha_emision, monto_total, estado, origen, ruta_archivo, created_at)
				values (:n, cast(:p as uuid), :t, 'FACTURA', :num, '2026-01-10', 32150, 'POR_REVISAR', 'OCR', 'x/a.jpg',
				    '2026-02-01T01:30:00Z') returning id""")
			.param("n", negocio)
			.param("p", proveedor)
			.param("t", tarea)
			.param("num", numero)
			.query(UUID.class)
			.single();
		jdbc.sql("""
				insert into public.comprobante_items
				    (comprobante_id, descripcion, cantidad, unidad, precio_unitario, subtotal, dudoso)
				values (:id, 'ARROZ LARGO FINO 1 KG', 2, 'KG', 1320, 2640, true)""").param("id", id).update();
		return id;
	}

	private UUID leido() {
		return leido(resto, central, "MM-002154");
	}

	private static String item(UUID insumo, String descripcion, String cantidad, String unidad, String subtotal,
			boolean excluido) {
		return """
				{"descripcion": "%s", "cantidad": %s, "unidad": %s, "precio": null, "subtotal": %s, "dudoso": false,
				 "excluido": %s, "ingredienteId": %s}""".formatted(descripcion, cantidad,
				unidad == null ? null : "\"" + unidad + "\"", subtotal, excluido,
				insumo == null ? null : "\"" + insumo + "\"");
	}

	private static String item(UUID insumo, String cantidad, String unidad, String subtotal) {
		return item(insumo, "Renglón", cantidad, unidad, subtotal, false);
	}

	private String datos(String tipo, String numero, String fecha, String total, String... items) {
		return """
				{"tipo": "%s", "proveedorId": "%s", "numero": %s, "fecha": %s, "total": %s, "dudas": ["total", "raro"],
				 "items": [%s]}""".formatted(tipo, central, numero == null ? null : "\"" + numero + "\"",
				fecha == null ? null : "\"" + fecha + "\"", total, String.join(",", items));
	}

	private String factura(String... items) {
		return datos("FACTURA", "MM-002154", "2026-01-10", "32150", items);
	}

	private String cp051() {
		return factura(item(harina, "HARINA 000 X 25 KG", "25", "KG", "24500", false),
				item(aceite, "ACEITE OLIVA 1 L", "1", "L", "4120", false),
				item(arroz, "ARROZ LARGO FINO 1 KG", "2", "KG", "2640", false),
				item(sal, "SAL FINA 500 G", "0.5", "KG", "890", false));
	}

	private MvcTestResult pedir(HttpMethod metodo, String camino, String cuerpo) {
		var pedido = mvc.method(metodo)
			.uri(camino.isEmpty() ? "/comprobantes" : "/comprobantes/" + camino)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString());
		return cuerpo == null ? pedido.exchange()
				: pedido.contentType(MediaType.APPLICATION_JSON).content(cuerpo).exchange();
	}

	private MvcTestResult ver(UUID id) {
		return pedir(HttpMethod.GET, id.toString(), null);
	}

	private MvcTestResult guardar(UUID id, String datos) {
		return pedir(HttpMethod.PUT, id.toString(), datos);
	}

	private MvcTestResult confirmar(UUID id, String datos) {
		return pedir(HttpMethod.POST, id + "/confirmar", datos);
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	private String estado(UUID id) {
		return jdbc.sql("select estado from public.comprobantes where id = :id").param("id", id).query(String.class)
			.single();
	}

	private BigDecimal precio(UUID insumo) {
		return jdbc.sql("select costo_unitario_actual from public.ingredientes where id = :id")
			.param("id", insumo)
			.query(BigDecimal.class)
			.single();
	}

	private int historial() {
		return jdbc.sql("""
				select count(*) from public.historial_precios h join public.ingredientes i on i.id = h.ingrediente_id
				where i.negocio_id = :n""").param("n", resto).query(Integer.class).single();
	}

	private List<String> provistos() {
		return jdbc.sql("""
				select i.nombre from public.proveedores_ingredientes pi join public.ingredientes i
				on i.id = pi.ingrediente_id where pi.proveedor_id = :p and pi.activo order by i.nombre""")
			.param("p", central)
			.query(String.class)
			.list();
	}

	private void sinCambios(UUID id) {
		assertThat(estado(id)).isEqualTo("POR_REVISAR");
		assertThat(historial()).isZero();
		assertThat(precio(harina)).isEqualByComparingTo("960");
		assertThat(provistos()).isEmpty();
	}

	@Test
	void id3VerLoLeidoConSugerenciasYDudas() {
		assertThat(ver(leido())).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"tipo": "FACTURA", "origen": "IMAGEN", "proveedorId": "%s", "proveedorLeido": "MAYORISTA CENTRAL",
				 "cuitLeido": "%s", "inactivo": null, "numero": "MM-002154", "fecha": "2026-01-10", "total": 32150.00,
				 "impuestos": 100.50, "dudas": ["fecha", "total"], "repetido": null,
				 "items": [{"descripcion": "ARROZ LARGO FINO 1 KG", "cantidad": 2.000, "unidad": "KG",
				   "precio": 1320.00, "subtotal": 2640.00, "dudoso": true, "excluido": false, "ingredienteId": null,
				   "sugerido": "%s"}],
				 "insumos": [{"nombre": "Aceite de oliva", "precio": null, "ultimaFactura": null}, {"nombre": "Arroz"},
				   {"nombre": "Harina 000", "unidad": "KG", "precio": 960.00}, {"nombre": "Sal"}]}"""
			.formatted(central, CUIT, arroz));
	}

	@Test
	void pp1ElProveedorSeReconocePorSuCuitAunqueSeHayaCreadoDespues() {
		UUID id = leido(resto, null, "1");
		assertThat(ver(id)).bodyJson().extractingPath("$.proveedorId").isEqualTo(central.toString());

		jdbc.sql("update public.proveedores set activo = false where id = :p").param("p", central).update();
		for (UUID c : List.of(id, leido(resto, central, "2"))) {
			assertThat(ver(c)).bodyJson().isLenientlyEqualTo("""
					{"proveedorId": null, "inactivo": {"id": "%s", "razonSocial": "Mayorista Central"}}"""
				.formatted(central));
		}
		assertThat(confirmar(id, cp051())).hasStatus(404);

		jdbc.sql("update public.proveedores set cuit = '30-50001091-2' where id = :p").param("p", central).update();
		assertThat(ver(id)).bodyJson().isLenientlyEqualTo("{\"proveedorId\": null, \"inactivo\": null}");
	}

	@Test
	void id3ElBorradorSeGuardaIncompletoYNoCambiaPrecios() {
		UUID id = leido();
		assertThat(guardar(id, datos("REMITO", " b - 7 ", null, null, item(harina, "Primero", "null", null, "null", false),
				item(null, "Segundo", "0.5", "KG", "890", true)))).hasStatus(204);
		sinCambios(id);
		assertThat(ver(id)).bodyJson().isLenientlyEqualTo("""
				{"tipo": "REMITO", "numero": "B-7", "fecha": null, "total": null, "dudas": ["total"],
				 "items": [{"descripcion": "Primero", "cantidad": null, "ingredienteId": "%s", "sugerido": null},
				   {"descripcion": "Segundo", "cantidad": 0.500, "excluido": true, "dudoso": false}]}"""
			.formatted(harina));
		assertThat(guardar(id, factura())).hasStatus(204);
		assertThat(ver(id)).bodyJson().extractingPath("$.items").asArray().isEmpty();
	}

	@Test
	void cp051ConfirmaLaFacturaDeCuatroItems() {
		UUID id = leido();
		assertThat(confirmar(id, cp051())).hasStatus(204);

		assertThat(jdbc.sql("select estado, confirmado_por, confirmado_at is not null as fechado "
				+ "from public.comprobantes where id = :id").param("id", id).query().singleRow())
			.containsEntry("estado", "CONFIRMADO")
			.containsEntry("confirmado_por", ana)
			.containsEntry("fechado", true);
		assertThat(precio(harina)).isEqualByComparingTo("980");
		assertThat(precio(aceite)).isEqualByComparingTo("4120");
		assertThat(precio(arroz)).isEqualByComparingTo("1320");
		assertThat(precio(sal)).isEqualByComparingTo("1780");
		assertThat(jdbc.sql("""
				select count(*) from public.historial_precios
				where comprobante_id = :id and origen = 'FACTURA' and usuario_id = :u and not anulado""")
			.param("id", id)
			.param("u", ana)
			.query(Integer.class)
			.single()).isEqualTo(4);
		assertThat(provistos()).containsExactly("Aceite de oliva", "Arroz", "Harina 000", "Sal");

		esError(ver(id), 409, ServicioRevision.NO_SE_REVISA);
		esError(guardar(id, cp051()), 409, ServicioRevision.NO_SE_REVISA);
		esError(confirmar(id, cp051()), 409, ServicioRevision.NO_SE_REVISA);
		assertThat(historial()).isEqualTo(4);
		assertThat(ver(leido(resto, central, "OTRA"))).bodyJson().extractingPath("$.insumos[2].ultimaFactura")
			.isEqualTo("2026-01-10");
	}

	@Test
	void cp052UnRepetidoNoSeConfirma() {
		assertThat(confirmar(leido(), cp051())).hasStatus(204);
		UUID copia = leido();
		assertThat(ver(copia)).bodyJson().extractingPath("$.repetido").isEqualTo("2026-01-31");
		MvcTestResult r = confirmar(copia, cp051().replace("MM-002154", "mm - 002154"));
		esError(r, 409, "Este comprobante ya fue cargado el 31/01/2026");
		assertThat(r).bodyJson().extractingPath("$.detalles").asArray().containsExactly("numero");
		assertThat(estado(copia)).isEqualTo("POR_REVISAR");
		assertThat(historial()).isEqualTo(4);

		// Un remito con el mismo número es otro comprobante.
		assertThat(confirmar(copia, cp051().replace("FACTURA", "REMITO"))).hasStatus(204);
	}

	@Test
	void cp052DosCopiasALaVezConfirmanUnaSola() {
		List<UUID> copias = List.of(leido(), leido(), leido());
		List<Integer> estados = copias.stream()
			.map(id -> CompletableFuture.supplyAsync(() -> confirmar(id, cp051())))
			.toList()
			.stream()
			.map(f -> f.join().getResponse().getStatus())
			.sorted()
			.toList();
		assertThat(estados).containsExactly(204, 409, 409);
		assertThat(historial()).isEqualTo(4);
	}

	@Test
	void id3FacturasDistintasALaVezNoSeTraban() {
		String alReves = factura(item(sal, "1", "KG", "1700"), item(arroz, "1", "KG", "1300"),
				item(aceite, "1", "L", "4000"), item(harina, "1", "KG", "900"));
		List<CompletableFuture<Integer>> pedidos = Stream.iterate(0, i -> i < 12, i -> i + 1).map(i -> {
			UUID id = leido();
			String datos = (i % 2 == 0 ? cp051() : alReves).replace("MM-002154", "N-" + i);
			return CompletableFuture.supplyAsync(() -> confirmar(id, datos).getResponse().getStatus());
		}).toList();
		assertThat(pedidos).allSatisfy(p -> assertThat(p.join()).isEqualTo(204));
		assertThat(historial()).isEqualTo(48);
	}

	@Test
	void cp053UnTotalDistintoDeLaSumaNoFrena() {
		String datos = cp051().replaceFirst("\"total\": [0-9.]+", "\"total\": 40000");
		assertThat(datos).as("el total cambió").isNotEqualTo(cp051());
		UUID id = leido();
		assertThat(confirmar(id, datos)).hasStatus(204);
		assertThat(estado(id)).isEqualTo("CONFIRMADO");
		assertThat(precio(harina)).as("los precios salen de los ítems").isEqualByComparingTo("980");
	}

	@Test
	void cp054SinVincularNoSeConfirmaHastaVincularloODejarloAfuera() {
		UUID id = leido();
		String harinaBien = item(harina, "25", "KG", "24500");
		esError(confirmar(id, factura(harinaBien, item(null, "1", "UNIDAD", "500"))), 400,
				ServicioRevision.SIN_VINCULAR);
		sinCambios(id);
		assertThat(confirmar(id, factura(harinaBien, item(sal, "Lavandina", "1", "UNIDAD", "500", true)))).hasStatus(204);
		assertThat(historial()).isOne();
		assertThat(provistos()).containsExactly("Harina 000");
		assertThat(jdbc.sql("select count(*) from public.comprobante_items where comprobante_id = :id and excluido")
			.param("id", id)
			.query(Integer.class)
			.single()).isOne();
	}

	@Test
	void id3LoQueFaltaParaConfirmar() {
		UUID id = leido();
		String bien = item(harina, "25", "KG", "24500");
		esError(confirmar(id, factura(bien).replace("\"" + central + "\"", "null")), 400,
				ServicioRevision.FALTA_PROVEEDOR);
		esError(confirmar(id, datos("FACTURA", "  ", "2026-01-10", "1", bien)), 400, ServicioRevision.FALTA_NUMERO);
		for (String fecha : new String[] { null, "2199-01-01", "0206-01-10" }) {
			esError(confirmar(id, datos("FACTURA", "1", fecha, "1", bien)), 400, ServicioRevision.FECHA_INVALIDA);
		}
		esError(confirmar(id, datos("FACTURA", "1", "2026-01-10", "null", bien)), 400, ServicioRevision.FALTA_TOTAL);
		esError(confirmar(id, factura()), 400, ServicioRevision.SIN_ITEMS);
		esError(confirmar(id, factura(item(harina, "x", "1", "KG", "1", true))), 400, ServicioRevision.SIN_ITEMS);
		esError(confirmar(id, factura(item(harina, "0", "KG", "1"))), 400, ServicioRevision.FALTA_CANTIDAD);
		esError(confirmar(id, factura(item(harina, "1", null, "1"))), 400, ServicioRevision.FALTA_CANTIDAD);
		esError(confirmar(id, factura(item(harina, "4", "UNIDAD", "1"))), 400, ServicioRevision.OTRA_UNIDAD);
		esError(confirmar(id, factura(item(harina, "4", "KG", "0"))), 400, ServicioRevision.FALTA_PRECIO);
		sinCambios(id);
	}

	@Test
	void id3DatosInvalidos() {
		UUID id = leido();
		for (String malo : List.of(datos("MENU", "1", null, "1"), datos("FACTURA", "1".repeat(31), null, "1"),
				datos("FACTURA", "1", null, "-1"), datos("FACTURA", "1", null, "1e20"), factura("null"),
				factura(item(null, " ", "1", "KG", "1", false)), factura(item(null, "1", "LIBRA", "1")),
				factura(item(null, "-1", "KG", "1")), factura(item(null, "x".repeat(201), "1", "KG", "1", false)),
				datos("FACTURA", "1", "ayer", "1"))) {
			esError(guardar(id, malo), 400, "Revisá los datos ingresados.");
		}
		assertThat(guardar(id, "{\"tipo\": \"FACTURA\"}")).hasStatus(204);
	}

	@Test
	void in7GuardaElPrecioEnLaUnidadDelInsumoYPromediaLosRepetidos() {
		UUID pimienta = insumo(resto, "Pimienta", "G", 0);
		assertThat(confirmar(leido(), factura(item(pimienta, "0.5", "KG", "890"), item(harina, "10", "KG", "9000"),
				item(harina, "30", "KG", "30000")))).hasStatus(204);
		assertThat(precio(pimienta)).isEqualByComparingTo("1.78");
		assertThat(precio(harina)).isEqualByComparingTo("975");
		assertThat(historial()).isEqualTo(2);
	}

	@Test
	void id3UnRemitoSinTotalNoCambiaPrecios() {
		UUID id = leido();
		assertThat(confirmar(id, datos("REMITO", "R-1", "2026-01-10", "null", item(harina, "25", "KG", "24500"),
				item(sal, "1", "KG", "null")))).hasStatus(204);
		assertThat(estado(id)).isEqualTo("CONFIRMADO");
		assertThat(historial()).isZero();
		assertThat(precio(harina)).isEqualByComparingTo("960");
		assertThat(provistos()).containsExactly("Harina 000", "Sal");
	}

	@Test
	void id3SiFallaUnInsumoNoQuedaNada() {
		// Un gramo a menos de medio centavo queda en cero, y eso se descubre al guardar el último precio.
		UUID agua = insumo(resto, "Agua", "ML", 0);
		jdbc.sql("update public.ingredientes set id = 'ffffffff-ffff-4fff-bfff-ffffffffffff' where id = :id")
			.param("id", agua)
			.update();
		agua = UUID.fromString("ffffffff-ffff-4fff-bfff-ffffffffffff");
		try {
			UUID id = leido();
			esError(confirmar(id, factura(item(harina, "25", "KG", "24500"), item(agua, "1000", "L", "10"))), 400,
					ServicioCostos.PRECIO_INVALIDO);
			sinCambios(id);
			assertThat(jdbc.sql("select descripcion from public.comprobante_items where comprobante_id = :id")
				.param("id", id)
				.query(String.class)
				.list()).containsExactly("ARROZ LARGO FINO 1 KG");
		}
		finally {
			jdbc.sql("delete from public.ingredientes where id = :id").param("id", agua).update();
		}
	}

	@Test
	void id3RecuerdaLoQueSeEligioParaElMismoProveedor() {
		assertThat(confirmar(leido(), factura(item(aceite, "ACE. OL. PREMIUM", "1", "L", "4120", false),
				item(harina, "ARROZ LARGO FINO 1 KG", "1", "KG", "900", false)))).hasStatus(204);
		UUID otra = leido(resto, null, "OTRA");
		jdbc.sql("update public.comprobante_items set descripcion = 'Ace Ol Premium', unidad = 'L' "
				+ "where comprobante_id = :id").param("id", otra).update();
		assertThat(ver(otra)).bodyJson().extractingPath("$.items[0].sugerido").isEqualTo(aceite.toString());

		// Con otro proveedor elegido en la pantalla, esas compras no cuentan.
		UUID nuevo = jdbc.sql("insert into public.proveedores (negocio_id, razon_social, cuit) "
				+ "values (:n, 'Nuevo', '30-50001091-2') returning id").param("n", resto).query(UUID.class).single();
		assertThat(pedir(HttpMethod.GET, otra + "?proveedorId=" + nuevo, null)).bodyJson()
			.extractingPath("$.items[0].sugerido")
			.isNull();
	}

	private MvcTestResult crear(String datos) {
		return pedir(HttpMethod.POST, "manuales", datos);
	}

	private MvcTestResult crearConfirmado(String datos) {
		return pedir(HttpMethod.POST, "manuales/confirmar", datos);
	}

	private List<String> comprobantes() {
		return jdbc.sql("select estado || ' ' || origen from public.comprobantes where negocio_id = :n order by created_at")
			.param("n", resto)
			.query(String.class)
			.list();
	}

	@Test
	void id4CargaUnaFacturaAManoYLaConfirma() {
		assertThat(pedir(HttpMethod.GET, "nuevo", null)).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"tipo": "FACTURA", "origen": "MANUAL", "aMano": true, "proveedorId": null, "numero": null,
				 "dudas": [], "repetido": null, "items": [], "insumos": [{"nombre": "Aceite de oliva"},
				   {"nombre": "Arroz"}, {"nombre": "Harina 000", "precio": 960.00}, {"nombre": "Sal"}]}""");
		assertThat(comprobantes()).isEmpty();

		assertThat(crearConfirmado(cp051())).hasStatus(204);
		assertThat(comprobantes()).containsExactly("CONFIRMADO MANUAL");
		assertThat(precio(harina)).isEqualByComparingTo("980");
		assertThat(historial()).isEqualTo(4);
		assertThat(provistos()).hasSize(4);
		assertThat(pedir(HttpMethod.GET, "", null)).bodyJson().isLenientlyEqualTo(
				"{\"comprobantes\": [{\"origen\": \"MANUAL\", \"numero\": \"MM-002154\", \"estado\": \"CONFIRMADO\"}]}");
	}

	@Test
	void id4UnRemitoAManoNoCambiaPrecios() {
		assertThat(crearConfirmado(datos("REMITO", "R-1", "2026-01-10", null, item(harina, "25", "KG", null))))
			.hasStatus(204);
		assertThat(comprobantes()).containsExactly("CONFIRMADO MANUAL");
		assertThat(historial()).isZero();
	}

	@Test
	void id4ElBorradorAManoSeSigueDespues() {
		MvcTestResult r = crear("{\"tipo\": \"REMITO\", \"proveedorId\": \"%s\"}".formatted(central));
		assertThat(r).hasStatus(201);
		UUID id = jdbc.sql("select id from public.comprobantes where negocio_id = :n").param("n", resto)
			.query(UUID.class)
			.single();
		assertThat(r).bodyJson().extractingPath("$.id").isEqualTo(id.toString());
		sinCambios(id);
		assertThat(ver(id)).bodyJson().isLenientlyEqualTo(
				"{\"tipo\": \"REMITO\", \"origen\": \"MANUAL\", \"aMano\": true, \"proveedorId\": \"%s\"}".formatted(central));
		assertThat(confirmar(id, cp051())).hasStatus(204);
		assertThat(comprobantes()).containsExactly("CONFIRMADO MANUAL");
	}

	@Test
	void id4SiNoSePuedeConfirmarNoQuedaNada() {
		esError(crearConfirmado(factura(item(null, "1", "KG", "1"))), 400, ServicioRevision.SIN_VINCULAR);
		esError(crearConfirmado(datos("FACTURA", null, "2026-01-10", "1", item(harina, "1", "KG", "1"))), 400,
				ServicioRevision.FALTA_NUMERO);
		assertThat(comprobantes()).isEmpty();
		assertThat(confirmar(leido(), cp051())).hasStatus(204);
		esError(crearConfirmado(cp051()), 409, "Este comprobante ya fue cargado el 31/01/2026");
		assertThat(comprobantes()).containsExactly("CONFIRMADO OCR");
		assertThat(historial()).isEqualTo(4);
	}

	@Test
	void id4LaMismaFacturaDosVecesALaVezQuedaUnaSola() {
		List<Integer> estados = Stream.of(1, 2, 3)
			.map(i -> CompletableFuture.supplyAsync(() -> crearConfirmado(cp051())))
			.toList()
			.stream()
			.map(f -> f.join().getResponse().getStatus())
			.sorted()
			.toList();
		assertThat(estados).containsExactly(204, 409, 409);
		assertThat(comprobantes()).containsExactly("CONFIRMADO MANUAL");
	}

	/** Como lo deja el servicio OCR cuando no lo puede leer. */
	private UUID conError() {
		UUID id = leido(resto, null, null);
		jdbc.sql("delete from public.comprobante_items where comprobante_id = :id").param("id", id).update();
		jdbc.sql("""
				update public.tareas_ocr set estado = 'ERROR', error = 'No se pudo leer', resultado = null
				where id = (select tarea_ocr_id from public.comprobantes where id = :id)""").param("id", id).update();
		jdbc.sql("update public.comprobantes set estado = 'CON_ERROR' where id = :id").param("id", id).update();
		return id;
	}

	@Test
	void cp044UnoConErrorSeCompletaAManoYConservaSuArchivo() {
		UUID id = conError();
		assertThat(ver(id)).hasStatusOk().bodyJson().isLenientlyEqualTo(
				"{\"tipo\": \"FACTURA\", \"origen\": \"IMAGEN\", \"aMano\": true, \"dudas\": [], \"items\": []}");
		assertThat(comprobantes()).containsExactly("CON_ERROR OCR");

		assertThat(guardar(id, factura())).hasStatus(204);
		assertThat(comprobantes()).containsExactly("POR_REVISAR MANUAL");
		assertThat(ver(id)).bodyJson().isLenientlyEqualTo("{\"origen\": \"IMAGEN\", \"aMano\": true}");
		assertThat(pedir(HttpMethod.GET, "", null)).bodyJson().extractingPath("$.comprobantes[0].motivo").isNull();
		assertThat(confirmar(id, cp051())).hasStatus(204);
		assertThat(estado(id)).isEqualTo("CONFIRMADO");
	}

	@Test
	void id21UnoConErrorSeConfirmaDeUnaVez() {
		assertThat(confirmar(conError(), cp051())).hasStatus(204);
		assertThat(comprobantes()).containsExactly("CONFIRMADO MANUAL");
		assertThat(historial()).isEqualTo(4);
	}

	@Test
	void cp121LaCargaAManoRechazaLoAjenoYAlCocinero() {
		UUID otro = negocio();
		String insumoAjeno = factura(item(insumo(otro, "Harina", "KG", 1), "1", "KG", "1"));
		String proveedorAjeno = cp051().replace(central.toString(), proveedor(otro, true).toString());
		for (String ajeno : List.of(insumoAjeno, proveedorAjeno)) {
			assertThat(crear(ajeno)).hasStatus(404);
			assertThat(crearConfirmado(ajeno)).hasStatus(404);
		}
		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n").param("n", resto).update();
		assertThat(pedir(HttpMethod.GET, "nuevo", null)).hasStatus(403);
		assertThat(crear(cp051())).hasStatus(403);
		assertThat(crearConfirmado(cp051())).hasStatus(403);
		assertThat(comprobantes()).isEmpty();
	}

	@Test
	void cp121NadaDeOtroNegocio() {
		UUID otro = negocio();
		UUID ajeno = leido(otro, null, "1");
		assertThat(ver(ajeno)).hasStatus(404);
		assertThat(guardar(ajeno, cp051())).hasStatus(404);
		assertThat(confirmar(ajeno, cp051())).hasStatus(404);

		UUID propio = leido();
		String insumoAjeno = factura(item(insumo(otro, "Harina", "KG", 1), "1", "KG", "1"));
		assertThat(guardar(propio, insumoAjeno)).hasStatus(404);
		assertThat(confirmar(propio, insumoAjeno)).hasStatus(404);
		String proveedorAjeno = cp051().replace(central.toString(), proveedor(otro, true).toString());
		assertThat(guardar(propio, proveedorAjeno)).hasStatus(404);
		assertThat(confirmar(propio, proveedorAjeno)).hasStatus(404);
		sinCambios(propio);
	}

	@Test
	void id3ElCocineroNoRevisa() {
		UUID id = leido();
		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n").param("n", resto).update();
		assertThat(ver(id)).hasStatus(403);
		assertThat(guardar(id, cp051())).hasStatus(403);
		assertThat(confirmar(id, cp051())).hasStatus(403);
	}

}
