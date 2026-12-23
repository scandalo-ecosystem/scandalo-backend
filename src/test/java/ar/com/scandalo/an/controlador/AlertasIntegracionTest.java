package ar.com.scandalo.an.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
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
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Alertas de precio y de margen, y su bandeja (CU-26, CU-27, AN-1, AN-2, AN-5, CP-09, CP-11.4, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AlertasIntegracionTest {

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

	private UUID base;

	private UUID pizza;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
		queso = insumo(resto, "Queso mozzarella", "7800");
		base = insumo(resto, "Masa y salsa", "999.50");
		pizza = plato("Pizza mozzarella", 1, item(queso, "0.25", "KG"), item(base, "1", "KG"));
		assertThat(pedir(HttpMethod.PUT, "/platos/" + pizza + "/precio-carta", "{\"precio\": 8450}")).hasStatus2xxSuccessful();
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private UUID insumo(UUID negocio, String nombre, String precio) {
		return jdbc.sql("""
				with i as (insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				    values (:n, :nombre, 'KG', coalesce(cast(:p as numeric), 0)) returning id),
				h as (insert into public.historial_precios (ingrediente_id, precio_unitario, origen, usuario_id)
				    select id, cast(:p as numeric), 'AJUSTE_MANUAL', :u from i where cast(:p as numeric) is not null)
				select id from i""")
			.param("n", negocio)
			.param("nombre", nombre)
			.param("p", precio)
			.param("u", ana)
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

	private static String item(UUID insumo, String cantidad, String unidad) {
		return "{\"ingredienteId\": \"%s\", \"cantidad\": %s, \"unidad\": \"%s\", \"merma\": 0}".formatted(insumo,
				cantidad, unidad);
	}

	private static String cuerpo(String nombre, int porciones, String... items) {
		return """
				{"nombre": "%s", "categoria": "PRINCIPALES", "porciones": %d, "margenObjetivo": 65, "items": [%s]}"""
			.formatted(nombre, porciones, String.join(",", items));
	}

	private UUID plato(String nombre, int porciones, String... items) {
		assertThat(pedir(HttpMethod.POST, "/platos", cuerpo(nombre, porciones, items))).hasStatus(201);
		return jdbc.sql("select id from public.platos where negocio_id = :n and nombre = :nombre")
			.param("n", resto)
			.param("nombre", nombre)
			.query(UUID.class)
			.single();
	}

	private MvcTestResult ajustar(UUID insumo, String precio) {
		return pedir(HttpMethod.PUT, "/ingredientes/precios",
				"[{\"id\": \"%s\", \"precio\": %s}]".formatted(insumo, precio));
	}

	private UUID factura(String tipo, String numero, String... items) {
		UUID proveedor = jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit) values (:n, 'Mayorista', '30-71234567-1')
				on conflict do nothing returning id""")
			.param("n", resto)
			.query(UUID.class)
			.optional()
			.orElseGet(() -> jdbc.sql("select id from public.proveedores where negocio_id = :n")
				.param("n", resto)
				.query(UUID.class)
				.single());
		assertThat(pedir(HttpMethod.POST, "/comprobantes/manuales/confirmar", """
				{"tipo": "%s", "proveedorId": "%s", "numero": "%s", "fecha": "%s", "total": 1000, "items": [%s]}"""
			.formatted(tipo, proveedor, numero, LocalDate.now().minusDays(1), String.join(",", items))))
			.hasStatus(204);
		return jdbc.sql("select id from public.comprobantes where negocio_id = :n and numero_comprobante = :num")
			.param("n", resto)
			.param("num", numero)
			.query(UUID.class)
			.single();
	}

	private static String renglon(UUID insumo, String precio) {
		return """
				{"descripcion": "Renglón", "cantidad": 1, "unidad": "KG", "precio": %s, "subtotal": %s,
				 "dudoso": false, "excluido": false, "ingredienteId": "%s"}""".formatted(precio, precio, insumo);
	}

	private MvcTestResult anular(UUID comprobante) {
		return pedir(HttpMethod.POST, "/comprobantes/" + comprobante + "/anular", "");
	}

	/** «tipo severidad leída resuelta título», por tipo y título. */
	private List<String> alertas() {
		return jdbc.sql("""
				select concat_ws(' ', tipo_alerta, nivel_severidad, leida, resuelta, titulo) from public.alertas
				where negocio_id = :n order by tipo_alerta, titulo, resuelta desc""")
			.param("n", resto)
			.query(String.class)
			.list();
	}

	private MvcTestResult precioDeCarta(UUID plato, String precio) {
		return pedir(HttpMethod.PUT, "/platos/" + plato + "/precio-carta", "{\"precio\": " + precio + "}");
	}

	private MvcTestResult ver(String filtros) {
		return pedir(HttpMethod.GET, "/alertas" + filtros, "");
	}

	private UUID id(String tipo) {
		return jdbc.sql("select id from public.alertas where negocio_id = :n and tipo_alerta = :t")
			.param("n", resto)
			.param("t", tipo)
			.query(UUID.class)
			.single();
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	@Test
	void an1ElEjemploDeDominio() {
		assertThat(alertas()).isEmpty();

		assertThat(ajustar(queso, "8000")).hasStatus(204);

		assertThat(alertas())
			.containsExactly("MARGEN_EN_RIESGO WARNING f f Pizza mozzarella quedó con margen de 64,5%");
	}

	@Test
	void an1UnaFacturaGeneraYSuAnulacionResuelve() {
		UUID id = factura("FACTURA", "MM-1", renglon(queso, "8190"), renglon(base, "1149.43"));

		assertThat(alertas()).containsExactly("AUMENTO_PRECIO CRITICAL f f Masa y salsa aumentó 15,0%",
				"AUMENTO_PRECIO WARNING f f Queso mozzarella aumentó 5,0%",
				"MARGEN_EN_RIESGO WARNING f f Pizza mozzarella quedó con margen de 62,2%");
		assertThat(jdbc.sql("select mensaje from public.alertas where negocio_id = :n and entidad_id = :i")
			.param("n", resto)
			.param("i", queso)
			.query(String.class)
			.single())
			.isEqualTo("Mayorista lo facturó a $ 8.190 por kg (antes $ 7.800). Afecta el costo de 1 plato.");

		assertThat(anular(id)).hasStatus(204);
		assertThat(alertas()).hasSize(3).allMatch(a -> a.contains(" t t "));
	}

	@Test
	void an1AnularUnaFacturaMasBarataNoAlerta() {
		UUID id = factura("FACTURA", "MM-1", renglon(queso, "5000"));
		assertThat(anular(id)).hasStatus(204);
		assertThat(alertas()).isEmpty();
	}

	@Test
	void an1PrimerPrecioRemitoYAumentoChicoNoAlertan() {
		UUID sal = insumo(resto, "Sal", null);
		assertThat(ajustar(sal, "500")).hasStatus(204);
		factura("REMITO", "R-1", renglon(queso, "9000"));
		assertThat(ajustar(sal, "524.95")).hasStatus(204);
		assertThat(alertas()).isEmpty();
	}

	@Test
	void an1NoSeRepitenYSeActualizan() {
		assertThat(ajustar(queso, "8190")).hasStatus(204);
		assertThat(pedir(HttpMethod.POST, "/alertas/leidas", "")).hasStatus(204);

		// Sube 3%: no alcanza el umbral. El margen baja un poco más y se corrige sin volver a molestar.
		assertThat(ajustar(queso, "8435")).hasStatus(204);
		assertThat(alertas()).containsExactly("AUMENTO_PRECIO WARNING t f Queso mozzarella aumentó 5,0%",
				"MARGEN_EN_RIESGO WARNING t f Pizza mozzarella quedó con margen de 63,2%");

		// Otro aumento grande: las dos vuelven a quedar sin leer, el margen porque pasó a crítico.
		assertThat(ajustar(queso, "12000")).hasStatus(204);
		assertThat(alertas()).containsExactly("AUMENTO_PRECIO CRITICAL f f Queso mozzarella aumentó 42,3%",
				"MARGEN_EN_RIESGO CRITICAL f f Pizza mozzarella quedó con margen de 52,7%");

		// Bajó el precio: el aumento se cierra y el plato vuelve a su margen.
		assertThat(ajustar(queso, "7800")).hasStatus(204);
		assertThat(alertas()).hasSize(2).allMatch(a -> a.contains(" t t "));
	}

	@Test
	void an1ElPrecioDeCartaElObjetivoYElEstadoTambienCuentan() {
		assertThat(precioDeCarta(pizza, "8000")).hasStatus2xxSuccessful();
		assertThat(alertas()).containsExactly("MARGEN_EN_RIESGO WARNING f f Pizza mozzarella quedó con margen de 63,1%");
		assertThat(precioDeCarta(pizza, "9000")).hasStatus2xxSuccessful();
		assertThat(alertas()).hasSize(1).allMatch(a -> a.contains(" t t "));

		String receta = cuerpo("Pizza mozzarella", 1, item(queso, "0.25", "KG"), item(base, "1", "KG"));
		assertThat(pedir(HttpMethod.PUT, "/platos/" + pizza, receta.replace(": 65", ": 80"))).hasStatus2xxSuccessful();
		assertThat(alertas()).hasSize(2).last().asString().startsWith("MARGEN_EN_RIESGO CRITICAL f f");
		assertThat(pedir(HttpMethod.PUT, "/platos/" + pizza,
				receta.replace(": 65", ": 80").replaceFirst("\\{", "{\"activo\": false,"))).hasStatus2xxSuccessful();
		assertThat(alertas()).hasSize(2).allMatch(a -> a.contains(" t t "));
	}

	@Test
	void an1ResueltaAManoVuelveSoloSiElMargenCambia() {
		precioDeCarta(pizza, "8000");
		assertThat(pedir(HttpMethod.PATCH, "/alertas/" + id("MARGEN_EN_RIESGO"), "{\"resuelta\": true}")).hasStatus(204);

		String receta = cuerpo("Pizza", 1, item(queso, "0.25", "KG"), item(base, "1", "KG"));
		assertThat(pedir(HttpMethod.PUT, "/platos/" + pizza, receta)).hasStatus2xxSuccessful();
		assertThat(alertas()).hasSize(1);

		precioDeCarta(pizza, "7900");
		assertThat(alertas()).hasSize(2);
	}

	@Test
	void an1RespetaLosAvisosYElUmbralDelNegocio() {
		jdbc.sql("update public.negocios set alerta_precio = false, alerta_margen = false where id = :n")
			.param("n", resto)
			.update();
		assertThat(ajustar(queso, "12000")).hasStatus(204);
		assertThat(alertas()).isEmpty();

		jdbc.sql("update public.negocios set alerta_precio = true, umbral_aumento_pct = 20 where id = :n")
			.param("n", resto)
			.update();
		assertThat(ajustar(queso, "14000")).hasStatus(204);
		assertThat(alertas()).isEmpty();
		assertThat(ajustar(queso, "16800")).hasStatus(204);
		assertThat(alertas()).containsExactly("AUMENTO_PRECIO WARNING f f Queso mozzarella aumentó 20,0%");
	}

	private MvcTestResult configurar(String umbral, boolean precio, boolean margen) {
		return pedir(HttpMethod.PUT, "/alertas/configuracion",
				"{\"umbral\": %s, \"precio\": %s, \"margen\": %s, \"resumen\": true}".formatted(umbral, precio, margen));
	}

	@Test
	void an4ElUmbralNuevoRigeDesdeElProximoCambio() {
		assertThat(ver("/configuracion")).bodyJson()
			.isLenientlyEqualTo("{\"umbral\": 5, \"precio\": true, \"margen\": true, \"resumen\": true}");
		assertThat(configurar("10", true, false)).hasStatus(204);
		assertThat(ver("/configuracion")).bodyJson()
			.isLenientlyEqualTo("{\"umbral\": 10, \"precio\": true, \"margen\": false}");

		UUID sal = insumo(resto, "Sal", "10000");
		ajustar(sal, "10999");
		assertThat(alertas()).isEmpty();
		ajustar(insumo(resto, "Ajo", "100"), "110");
		ajustar(insumo(resto, "Miel", "100"), "130");
		assertThat(alertas()).containsExactlyInAnyOrder("AUMENTO_PRECIO WARNING f f Ajo aumentó 10,0%",
				"AUMENTO_PRECIO CRITICAL f f Miel aumentó 30,0%");
	}

	@ParameterizedTest
	@ValueSource(strings = { "0", "0.99", "100.01", "5.555", "null", "-5" })
	void an4UmbralInvalido(String umbral) {
		assertThat(configurar(umbral, false, false)).hasStatus(400)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo("Ingresá un porcentaje entre 1 y 100, con hasta 2 decimales.");
		assertThat(ver("/configuracion")).bodyJson().isLenientlyEqualTo("{\"umbral\": 5, \"precio\": true}");
	}

	@Test
	void an4ApagarYPrenderNoTocaLoAnterior() {
		precioDeCarta(pizza, "8000");
		assertThat(configurar("5", true, false)).hasStatus(204);
		assertThat(alertas()).hasSize(1);
		// Se corrige: la abierta se cierra aunque el aviso esté apagado, y no se crea otra.
		precioDeCarta(pizza, "20000");
		assertThat(alertas()).singleElement().asString().startsWith("MARGEN_EN_RIESGO WARNING t t");
		precioDeCarta(pizza, "7900");
		assertThat(alertas()).hasSize(1);

		assertThat(configurar("5", true, true)).hasStatus(204);
		assertThat(alertas()).hasSize(1);
		precioDeCarta(pizza, "7800");
		assertThat(alertas()).hasSize(2);
	}

	@Test
	void an4SoloElDuenoYSoloSuNegocio() {
		assertThat(pedir(HttpMethod.PUT, "/alertas/configuracion", "{\"umbral\": 5}")).hasStatus(400);
		UUID otro = negocio();
		assertThat(configurar("20", false, false)).hasStatus(204);
		assertThat(jdbc.sql("select umbral_aumento_pct || ' ' || alerta_precio from public.negocios where id = :n")
			.param("n", otro)
			.query(String.class)
			.single()).isEqualTo("5.00 true");
		for (String rol : List.of("ENCARGADO", "COCINERO")) {
			rol(rol);
			assertThat(ver("/configuracion")).hasStatus(403);
			assertThat(configurar("5", true, true)).hasStatus(403);
		}
	}

	@Test
	void an1AlEliminarSeBorranSusAlertas() {
		UUID sal = insumo(resto, "Sal", "100");
		ajustar(sal, "200");
		precioDeCarta(pizza, "8000");
		assertThat(alertas()).hasSize(2);

		assertThat(pedir(HttpMethod.DELETE, "/ingredientes/" + sal, "")).hasStatus(204);
		assertThat(pedir(HttpMethod.DELETE, "/platos/" + pizza, "")).hasStatus(204);
		assertThat(alertas()).isEmpty();
	}

	@Test
	void an1TodoONada() {
		plato("Enorme", 1, item(queso, "9000", "KG"));
		assertThat(ajustar(queso, "900000000")).hasStatus(400);
		assertThat(alertas()).isEmpty();
	}

	/** Como lo deja el servicio OCR, con su aviso. */
	private UUID leido(String estado) {
		UUID comprobante = jdbc.sql("""
				insert into public.comprobantes (negocio_id, tipo, estado, origen) values (:n, 'FACTURA', :e, 'OCR')
				returning id""")
			.param("n", resto)
			.param("e", estado)
			.query(UUID.class)
			.single();
		jdbc.sql("""
				insert into public.alertas
				    (negocio_id, tipo_alerta, nivel_severidad, titulo, mensaje, entidad_tipo, entidad_id)
				values (:n, 'OCR_PENDIENTE', 'INFO', 'Aviso', 'Aviso', 'COMPROBANTE', :c)""")
			.param("n", resto)
			.param("c", comprobante)
			.update();
		return comprobante;
	}

	private static final String BORRADOR = """
			{"tipo": "FACTURA", "proveedorId": null, "numero": null, "fecha": null, "total": null, "items": []}""";

	@Test
	void an1ElAvisoDeUnComprobanteSeCierraAlConfirmarlo() {
		UUID id = leido("POR_REVISAR");
		assertThat(pedir(HttpMethod.PUT, "/comprobantes/" + id , BORRADOR)).hasStatus2xxSuccessful();
		assertThat(alertas()).containsExactly("OCR_PENDIENTE INFO f f Aviso");

		UUID proveedor = jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit) values (:n, 'Mayorista', '30-71234567-1')
				returning id""").param("n", resto).query(UUID.class).single();
		assertThat(pedir(HttpMethod.POST, "/comprobantes/" + id + "/confirmar", """
				{"tipo": "FACTURA", "proveedorId": "%s", "numero": "A-1", "fecha": "%s", "total": 1000, "items": [%s]}"""
			.formatted(proveedor, LocalDate.now().minusDays(1), renglon(queso, "7800")))).hasStatus2xxSuccessful();
		assertThat(alertas()).containsExactly("OCR_PENDIENTE INFO t t Aviso");
	}

	@Test
	void an1ElAvisoDeErrorSeCierraAlCargarloAManoYSeBorraAlDescartar() {
		UUID aMano = leido("CON_ERROR");
		UUID descartado = leido("CON_ERROR");
		rol("ENCARGADO");
		assertThat(ver("?tipo=OCR_PENDIENTE")).bodyJson().isLenientlyEqualTo("""
				{"total": 2, "cantidades": {"bajas": 2}, "alertas": [{"estado": "CON_ERROR"}, {"estado": "CON_ERROR"}]}""");
		assertThat(pedir(HttpMethod.PUT, "/comprobantes/" + aMano , BORRADOR)).hasStatus2xxSuccessful();
		assertThat(pedir(HttpMethod.DELETE, "/comprobantes/" + descartado, "")).hasStatus(204);
		assertThat(alertas()).containsExactly("OCR_PENDIENTE INFO t t Aviso");
	}

	@Test
	void an2BandejaOrdenadaConFiltrosYCantidades() {
		ajustar(queso, "8190");
		ajustar(base, "3000");

		assertThat(ver("")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"total": 3, "cantidades": {"todas": 3, "sinLeer": 3, "altas": 2, "medias": 1, "bajas": 0},
				 "alertas": [{"severidad": "CRITICAL"}, {"severidad": "CRITICAL"},
				             {"severidad": "WARNING", "tipo": "AUMENTO_PRECIO", "entidadId": "%s", "leida": false}]}"""
			.formatted(queso));
		assertThat(ver("?severidad=WARNING")).bodyJson().extractingPath("$.total").isEqualTo(1);
		assertThat(ver("?tipo=MARGEN_EN_RIESGO")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "cantidades": {"todas": 1, "altas": 1, "medias": 0}}""");
		assertThat(ver("?tamano=2&pagina=2")).bodyJson().extractingPath("$.alertas.length()").isEqualTo(1);
		for (String mal : List.of("?tipo=OTRO", "?severidad=ALTA", "?pagina=0", "?tamano=101")) {
			assertThat(ver(mal)).hasStatus(400);
		}
	}

	@Test
	void an2MarcarLeidaYResuelta() {
		ajustar(queso, "8190");
		String precio = "/alertas/" + id("AUMENTO_PRECIO");

		assertThat(pedir(HttpMethod.PATCH, precio, "{\"resuelta\": false}")).hasStatus(204);
		assertThat(ver("?leida=false")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "cantidades": {"todas": 2, "sinLeer": 1}}""");
		assertThat(pedir(HttpMethod.PATCH, precio, "{\"resuelta\": true}")).hasStatus(204);
		// Marcarla de nuevo no la reabre.
		assertThat(pedir(HttpMethod.PATCH, precio, "{\"resuelta\": false}")).hasStatus(204);
		assertThat(ver("?resuelta=true")).bodyJson().extractingPath("$.alertas[0].tipo").isEqualTo("AUMENTO_PRECIO");
		assertThat(pedir(HttpMethod.GET, "/alertas/sin-leer", "")).bodyJson()
			.isLenientlyEqualTo("{\"cantidad\": 1}");
	}

	@Test
	void cp114YAn5AlertasPorRol() {
		ajustar(queso, "8190");
		UUID margen = id("MARGEN_EN_RIESGO");

		rol("ENCARGADO");
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "cantidades": {"todas": 1, "sinLeer": 1}, "alertas": [{"tipo": "AUMENTO_PRECIO"}]}""");
		assertThat(ver("?tipo=MARGEN_EN_RIESGO")).bodyJson()
			.isLenientlyEqualTo("{\"total\": 0, \"alertas\": [], \"cantidades\": {\"todas\": 0}}");
		assertThat(pedir(HttpMethod.GET, "/alertas/sin-leer", "")).bodyJson()
			.isLenientlyEqualTo("{\"cantidad\": 1}");
		assertThat(pedir(HttpMethod.PATCH, "/alertas/" + margen, "{\"resuelta\": true}")).hasStatus(404);
		assertThat(pedir(HttpMethod.POST, "/alertas/leidas", "")).hasStatus(204);

		rol("COCINERO");
		assertThat(ver("")).hasStatus(403);
		assertThat(pedir(HttpMethod.GET, "/alertas/sin-leer", "")).hasStatus(403);
		assertThat(pedir(HttpMethod.POST, "/alertas/leidas", "")).hasStatus(403);
		assertThat(pedir(HttpMethod.PATCH, "/alertas/" + margen, "{\"resuelta\": true}")).hasStatus(403);

		rol("DUENO");
		assertThat(ver("?leida=false")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "alertas": [{"tipo": "MARGEN_EN_RIESGO"}]}""");
	}

	@Test
	void cp12OtroNegocioNoLasVe() {
		ajustar(queso, "8190");
		UUID ajena = id("AUMENTO_PRECIO");

		resto = negocio();
		assertThat(ver("")).bodyJson().extractingPath("$.total").isEqualTo(0);
		assertThat(pedir(HttpMethod.PATCH, "/alertas/" + ajena, "{\"resuelta\": true}")).hasStatus(404);
		assertThat(pedir(HttpMethod.GET, "/platos?insumo=" + queso, "")).hasStatus(404);
	}

	@Test
	void an2PlatosAfectadosPorUnInsumo() {
		UUID sal = insumo(resto, "Sal", "100");
		plato("Pan", 1, item(sal, "1", "KG"));

		assertThat(pedir(HttpMethod.GET, "/platos?insumo=" + queso, "")).bodyJson().isLenientlyEqualTo("""
				{"total": 1, "insumo": "Queso mozzarella", "platos": [{"nombre": "Pizza mozzarella"}]}""");
		assertThat(pedir(HttpMethod.GET, "/platos", "")).bodyJson()
			.isLenientlyEqualTo("{\"total\": 2, \"insumo\": null}");
	}

	@Test
	void an1CambiosALaVezNoSeTraban() {
		List<CompletableFuture<Integer>> pedidos = IntStream.range(0, 24).mapToObj(i -> CompletableFuture.supplyAsync(() -> {
			MvcTestResult r = switch (i % 4) {
				case 0 -> ajustar(queso, String.valueOf(8000 + i * 500));
				case 1 -> ajustar(base, String.valueOf(1000 + i * 100));
				case 2 -> precioDeCarta(pizza, String.valueOf(8000 - i * 50));
				default -> pedir(HttpMethod.POST, "/alertas/leidas", "");
			};
			return r.getResponse().getStatus();
		})).toList();

		assertThat(pedidos).allSatisfy(p -> assertThat(p.join()).isBetween(200, 204));
		assertThat(jdbc.sql("select count(*) from public.alertas where negocio_id = :n and not resuelta")
			.param("n", resto)
			.query(Integer.class)
			.single()).isLessThanOrEqualTo(3);
	}

}
