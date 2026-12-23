package ar.com.scandalo.pp.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import com.jayway.jsonpath.JsonPath;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.correo.CanalCorreo;
import ar.com.scandalo.comun.correo.CanalCorreo.Correo;
import ar.com.scandalo.comun.correo.CanalCorreo.CorreoNoEnviado;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.error.ManejadorDeErrores;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.in.servicio.ServicioIngredientes;
import ar.com.scandalo.pp.servicio.ServicioPedidos;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Armar y enviar pedidos (CU-14, CU-15, PP-3, PP-4, SG-8, CP-10, CP-11, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class PedidosIntegracionTest {

	private static final LocalDate HOY = LocalDate.now(ZoneId.of("America/Argentina/Buenos_Aires"));

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private CanalCorreo canal;

	private final List<Correo> correos = new CopyOnWriteArrayList<>();

	private UUID ana;

	private UUID resto;

	private UUID sur;

	private UUID mozzarella;

	@BeforeEach
	void preparar() {
		when(canal.configurado()).thenReturn(true);
		doAnswer(i -> correos.add(i.getArgument(0))).when(canal).enviar(any());
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = crearNegocio();
		sur = proveedor("Lácteos del Sur S.R.L.", "30-71234567-1");
		mozzarella = insumo("Queso mozzarella", "KG", "4", "10", "16", "6330");
		provee(sur, mozzarella);
	}

	private UUID crearNegocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato Resto", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private UUID proveedor(String nombre, String cuit) {
		return jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit, telefono_whatsapp, email_pedidos)
				values (:n, :nombre, :cuit, '+54 11 5555-1234', 'lacteos@ejemplo.com') returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("cuit", cuit)
			.query(UUID.class)
			.single();
	}

	/** {@code hay} null lo deja sin registrar; {@code precio} 0, sin precio. */
	private UUID insumo(String nombre, String unidad, String hay, String minimo, String deseado, String precio) {
		UUID id = jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, stock_minimo, stock_deseado_optimo,
				    costo_unitario_actual, stock_actual)
				values (:n, :nombre, :u, cast(:minimo as numeric), cast(:deseado as numeric), cast(:precio as numeric),
				    coalesce(cast(:hay as numeric), 0)) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("u", unidad)
			.param("minimo", minimo)
			.param("deseado", deseado)
			.param("precio", precio)
			.param("hay", hay)
			.query(UUID.class)
			.single();
		if (hay != null) {
			jdbc.sql("""
					insert into public.movimientos_stock (negocio_id, ingrediente_id, tipo_movimiento, cantidad,
					    stock_resultante, motivo, usuario_id)
					values (:n, :i, 'AJUSTE_RECUENTO', cast(:hay as numeric), cast(:hay as numeric), 'Stock inicial', :u)""")
				.param("n", resto)
				.param("i", id)
				.param("hay", hay)
				.param("u", ana)
				.update();
		}
		return id;
	}

	private void provee(UUID proveedor, UUID insumo) {
		jdbc.sql("insert into public.proveedores_ingredientes (proveedor_id, ingrediente_id) values (:p, :i)")
			.param("p", proveedor)
			.param("i", insumo)
			.update();
	}

	private void sql(String sql, UUID id) {
		jdbc.sql(sql).param("id", id).update();
	}

	private MvcTestResult pedir(HttpMethod metodo, String ruta, String cuerpo) {
		var r = mvc.method(metodo)
			.uri(ruta)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString());
		return (cuerpo == null ? r : r.contentType(MediaType.APPLICATION_JSON).content(cuerpo)).exchange();
	}

	private MvcTestResult enviar(String ruta, String cuerpo) {
		return pedir(HttpMethod.POST, ruta, cuerpo);
	}

	private MvcTestResult ver(String ruta) {
		return pedir(HttpMethod.GET, ruta, null);
	}

	private static String item(UUID insumo, Object cantidad) {
		return "{\"ingredienteId\": \"%s\", \"cantidad\": %s}".formatted(insumo, cantidad);
	}

	private String pedido(String extra, String... items) {
		return "{\"proveedorId\": \"%s\", \"items\": [%s]%s}".formatted(sur, String.join(",", items), extra);
	}

	private UUID guardar(String extra, String... items) {
		MvcTestResult r = enviar("/pedidos", pedido(extra, items));
		assertThat(r).hasStatus(201);
		return UUID.fromString(leer(r, "$.id"));
	}

	private static String leer(MvcTestResult r, String camino) {
		return JsonPath.read(new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), camino);
	}

	private String mensaje(UUID id) {
		return leer(ver("/pedidos/" + id), "$.mensaje");
	}

	private static String envio(String canal, String mensaje) {
		return "{\"canal\": \"%s\", \"mensaje\": \"%s\"}".formatted(canal, mensaje.replace("\n", "\\n"));
	}

	private MvcTestResult mandar(UUID id, String canal) {
		return enviar("/pedidos/" + id + "/enviar", envio(canal, mensaje(id)));
	}

	private void sigueEn(UUID id, String estado, String canal) {
		assertThat(ver("/pedidos/" + id)).bodyJson()
			.isLenientlyEqualTo("{\"estado\": \"%s\", \"canal\": %s}".formatted(estado,
					canal == null ? null : "\"" + canal + "\""));
	}

	private static void esError(MvcTestResult r, int estado, String mensaje, Object... detalles) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
		assertThat(r).bodyJson()
			.extractingPath("$.detalles")
			.asArray()
			.containsExactly(Arrays.stream(detalles).map(String::valueOf).toArray());
	}

	private MvcTestResult sugerir(UUID proveedor, UUID insumo) {
		return enviar("/pedidos/sugerido", "{\"proveedorId\": %s, \"ingredienteId\": %s}"
			.formatted(proveedor == null ? null : "\"" + proveedor + "\"", insumo == null ? null : "\"" + insumo + "\""));
	}

	/** «nombre elegido stock cantidad precio subtotal» de cada insumo, en orden. */
	private static List<String> filas(MvcTestResult r) {
		List<java.util.Map<String, Object>> insumos = JsonPath
			.read(new String(r.getResponse().getContentAsByteArray(), StandardCharsets.UTF_8), "$.insumos");
		return insumos.stream()
			.map(i -> List.of("nombre", "elegido", "stock", "cantidad", "precio", "subtotal")
				.stream()
				.map(c -> i.get(c) instanceof Number n
						? new java.math.BigDecimal(n.toString()).stripTrailingZeros().toPlainString()
						: String.valueOf(i.get(c)))
				.collect(Collectors.joining(" ")))
			.toList();
	}

	@Test
	void cp101SugiereLoQueFaltaYQuedaEnBorrador() {
		provee(sur, insumo("Ricota", "KG", "2", "2", "4", "4300"));
		provee(sur, insumo("Crema", "L", "4", "10", null, "0"));
		provee(sur, insumo("Manteca", "KG", null, "3", "5", "5800"));
		provee(sur, insumo("Yogur", "L", "-1.5", "1", "2", "100"));
		insumo("Harina", "KG", "1", "5", "9", "900");
		assertThat(sugerir(sur, null)).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"proveedor": {"razonSocial": "Lácteos del Sur S.R.L.", "telefono": "+54 11 5555-1234"},
				 "sinRecibir": null}""");
		assertThat(filas(sugerir(sur, null))).containsExactly("Crema true 4 6 null null",
				"Queso mozzarella true 4 12 6330 75960", "Yogur true -1.5 3.5 100 350", "Manteca false null null 5800 null",
				"Ricota false 2 null 4300 null");

		UUID id = guardar("", item(mozzarella, 12));
		assertThat(ver("/pedidos/" + id)).bodyJson().isLenientlyEqualTo("""
				{"estado": "BORRADOR", "canal": null, "total": 75960, "enlace": null}""");
		assertThat(ver("/pedidos?proveedorId=" + sur)).bodyJson().isLenientlyEqualTo("""
				[{"id": "%s", "estado": "BORRADOR", "total": 75960, "insumos": 1}]""".formatted(id));
	}

	@Test
	void desdeLaAlertaEligeAlProveedorDeLaUltimaCompra() {
		UUID norte = proveedor("Norte", "30-70987654-2");
		provee(norte, mozzarella);
		assertThat(sugerir(null, mozzarella)).bodyJson()
			.extractingPath("$.proveedor.id")
			.isEqualTo(sur.toString());
		UUID factura = jdbc.sql("""
				insert into public.comprobantes (negocio_id, proveedor_id, tipo, numero_comprobante, fecha_emision,
				    monto_total, estado, origen) values (:n, :p, 'FACTURA', 'A-1', '2026-12-20', 1, 'CONFIRMADO', 'MANUAL')
				returning id""").param("n", resto).param("p", norte).query(UUID.class).single();
		jdbc.sql("""
				insert into public.comprobante_items (comprobante_id, ingrediente_id, descripcion, cantidad, unidad,
				    precio_unitario, subtotal) values (:c, :i, 'Queso', 1, 'KG', 1, 1)""")
			.param("c", factura)
			.param("i", mozzarella)
			.update();
		assertThat(sugerir(null, mozzarella)).bodyJson()
			.extractingPath("$.proveedor.id")
			.isEqualTo(norte.toString());
		sql("update public.proveedores set activo = false where id = :id", norte);
		assertThat(sugerir(null, mozzarella)).bodyJson()
			.extractingPath("$.proveedor.id")
			.isEqualTo(sur.toString());

		UUID huevos = insumo("Huevos", "UNIDAD", "1", "30", "60", "0");
		assertThat(sugerir(null, huevos)).bodyJson().extractingPath("$.proveedor").isNull();
		assertThat(filas(sugerir(null, huevos))).containsExactly("Huevos true 1 59 null null");
		// El que se elige a mano no lo vende, pero el insumo de la alerta sigue en el pedido.
		assertThat(sugerir(sur, huevos)).bodyJson().extractingPath("$.insumos[*].nombre").asArray()
			.containsExactly("Huevos", "Queso mozzarella");
		esError(sugerir(null, null), 400, ManejadorDeErrores.DATOS_INVALIDOS, "proveedorId");
	}

	@Test
	void calculaYArmaElMensajeSinPrecios() {
		UUID huevos = insumo("Huevos", "UNIDAD", null, null, null, "0");
		UUID ajo = insumo("Ajo", "UNIDAD", null, null, null, "10.555");
		String extra = ", \"entrega\": \"%s\", \"pago\": \"CUENTA_CORRIENTE\", \"observaciones\": \" Por la  puerta \""
			.formatted(HOY);
		MvcTestResult r = enviar("/pedidos/calculo",
				pedido(extra, item(mozzarella, "1200.5"), item(huevos, 30), item(ajo, 1)));
		assertThat(r).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"subtotales": {"%s": 7599165.00, "%s": 10.56}, "total": 7599175.56, "sinPrecio": 1}""".formatted(mozzarella,
				ajo));
		String dia = java.time.format.DateTimeFormatter.ofPattern("EEEE dd/MM", java.util.Locale.of("es", "AR"))
			.format(HOY);
		assertThat(leer(r, "$.mensaje")).isEqualTo("""
				Hola, Lácteos del Sur S.R.L. Les hacemos el siguiente pedido para Donato Resto:

				• Ajo: 1 unidad
				• Huevos: 30 unidades
				• Queso mozzarella: 1.200,5 kg

				Entrega: %s.
				Pago: cuenta corriente.
				Observaciones: Por la puerta

				¡Gracias!""".formatted(dia));
		sql("update public.proveedores set razon_social = 'Sur' where id = :id", sur);
		assertThat(leer(enviar("/pedidos/calculo", pedido("", item(mozzarella, 2))), "$.mensaje")).isEqualTo("""
				Hola, Sur. Les hacemos el siguiente pedido para Donato Resto:

				• Queso mozzarella: 2 kg

				¡Gracias!""");
	}

	@Test
	void cu14CantidadesInvalidas() {
		UUID ajo = insumo("Ajo", "UNIDAD", null, null, null, "1");
		esError(enviar("/pedidos", pedido("")), 400, ServicioPedidos.SIN_INSUMOS, "items");
		esError(enviar("/pedidos", pedido("", item(mozzarella, 0), item(ajo, -1))), 400,
				ServicioPedidos.CANTIDAD_INVALIDA, mozzarella, ajo);
		esError(enviar("/pedidos", pedido("", item(mozzarella, null))), 400, ServicioPedidos.CANTIDAD_INVALIDA,
				mozzarella);
		esError(enviar("/pedidos", pedido("", item(mozzarella, "0.0001"))), 400, ServicioPedidos.CANTIDAD_INVALIDA,
				mozzarella);
		esError(enviar("/pedidos", pedido("", item(mozzarella, "1e12"))), 400, ServicioPedidos.CANTIDAD_EXCEDIDA,
				mozzarella);
		// Entra la cantidad, pero no el total.
		esError(enviar("/pedidos", pedido("", item(mozzarella, "999999999"))), 400,
				ServicioPedidos.CANTIDAD_EXCEDIDA, mozzarella);
		esError(enviar("/pedidos", pedido("", item(mozzarella, 1), item(mozzarella, 2))), 400,
				ManejadorDeErrores.DATOS_INVALIDOS, "items");
		esError(enviar("/pedidos", pedido("", "null")), 400, ManejadorDeErrores.DATOS_INVALIDOS, "items");
		String[] muchos = IntStream.range(0, 201).mapToObj(i -> item(UUID.randomUUID(), 1)).toArray(String[]::new);
		esError(enviar("/pedidos", pedido("", muchos)), 400, ManejadorDeErrores.DATOS_INVALIDOS, "items");
		esError(enviar("/pedidos", "{\"items\": [%s]}".formatted(item(ajo, 1))), 400,
				ManejadorDeErrores.DATOS_INVALIDOS, "proveedorId");
		assertThat(ver("/pedidos?proveedorId=" + sur)).bodyJson().extractingPath("$").asArray().isEmpty();
	}

	@Test
	void validaLaEntregaYLasObservaciones() {
		for (LocalDate mala : List.of(HOY.minusDays(1), HOY.plusYears(1).plusDays(1))) {
			esError(enviar("/pedidos", pedido(", \"entrega\": \"" + mala + "\"", item(mozzarella, 1))), 400,
					ServicioPedidos.ENTREGA_INVALIDA, "entrega");
		}
		esError(enviar("/pedidos", pedido(", \"observaciones\": \"" + "a".repeat(301) + "\"", item(mozzarella, 1))),
				400, ManejadorDeErrores.DATOS_INVALIDOS, "observaciones");
		guardar(", \"entrega\": \"" + HOY + "\"", item(mozzarella, 1));
	}

	@Test
	void cambiaYEliminaUnBorrador() {
		UUID ajo = insumo("Ajo", "UNIDAD", null, null, null, "10");
		UUID id = guardar(", \"pago\": \"EFECTIVO\", \"observaciones\": \"Temprano\"", item(mozzarella, 12));
		assertThat(pedir(HttpMethod.PUT, "/pedidos/" + id, pedido("", item(ajo, 3)))).hasStatus(204);
		assertThat(ver("/pedidos/" + id)).bodyJson().isLenientlyEqualTo("""
				{"total": 30, "pago": null, "observaciones": null}""");
		assertThat(filas(ver("/pedidos/" + id))).containsExactly("Ajo true null 3 10 30",
				"Queso mozzarella false 4 12 6330 75960");
		UUID norte = proveedor("Norte", "30-70987654-2");
		esError(pedir(HttpMethod.PUT, "/pedidos/" + id,
				pedido("", item(ajo, 3)).replace(sur.toString(), norte.toString())), 400,
				ManejadorDeErrores.DATOS_INVALIDOS, "proveedorId");
		assertThat(pedir(HttpMethod.DELETE, "/pedidos/" + id, null)).hasStatus(204);
		assertThat(ver("/pedidos/" + id)).hasStatus(404);
	}

	@Test
	void unInsumoPedidoNoSeEliminaNiCambiaDeUnidad() {
		UUID ajo = insumo("Ajo", "UNIDAD", null, null, null, "0");
		UUID id = guardar("", item(ajo, 3));
		esError(pedir(HttpMethod.DELETE, "/ingredientes/" + ajo, null), 409, ServicioIngredientes.CON_PEDIDOS);
		esError(pedir(HttpMethod.PUT, "/ingredientes/" + ajo, "{\"nombre\": \"Ajo\", \"unidad\": \"KG\"}"), 409,
				ServicioIngredientes.UNIDAD_FIJA, "unidad");
		pedir(HttpMethod.DELETE, "/pedidos/" + id, null);
		assertThat(pedir(HttpMethod.DELETE, "/ingredientes/" + ajo, null)).hasStatus(204);
	}

	@Test
	void cp102WhatsApp() {
		UUID id = guardar(", \"observaciones\": \"50% & más + #1\"", item(mozzarella, 12));
		String mensaje = mensaje(id);
		MvcTestResult r = mandar(id, "WHATSAPP");
		assertThat(r).hasStatusOk();
		String enlace = leer(r, "$.enlace");
		assertThat(enlace).startsWith("https://wa.me/5491155551234?text=Hola%2C%20L").doesNotContain("+", "&", "#");
		assertThat(URLDecoder.decode(enlace.split("text=")[1], StandardCharsets.UTF_8)).isEqualTo(mensaje);
		assertThat(correos).isEmpty();
		assertThat(ver("/pedidos/" + id)).bodyJson().isLenientlyEqualTo("""
				{"estado": "ENVIADO", "canal": "WHATSAPP", "enlace": "%s", "insumos": [{"nombre": "Queso mozzarella"}]}"""
			.formatted(enlace));
		assertThat(ver("/pedidos/" + id)).bodyJson().extractingPath("$.enviado").isNotNull();
		assertThat(sugerir(sur, null)).bodyJson().extractingPath("$.sinRecibir").isNotNull();

		// Ya enviado no se toca, salvo que no se haya mandado.
		esError(mandar(id, "EMAIL"), 409, ServicioPedidos.YA_ENVIADO);
		esError(pedir(HttpMethod.PUT, "/pedidos/" + id, pedido("", item(mozzarella, 1))), 409,
				ServicioPedidos.YA_ENVIADO);
		esError(pedir(HttpMethod.DELETE, "/pedidos/" + id, null), 409, ServicioPedidos.YA_ENVIADO);
		assertThat(enviar("/pedidos/" + id + "/reabrir", "")).hasStatus(204);
		sigueEn(id, "BORRADOR", null);
		esError(enviar("/pedidos/" + id + "/reabrir", ""), 409, ServicioPedidos.NO_SE_REABRE);
		assertThat(mandar(id, "EMAIL")).hasStatusOk();
		esError(enviar("/pedidos/" + id + "/reabrir", ""), 409, ServicioPedidos.NO_SE_REABRE);
	}

	@Test
	void porCorreoRespondeAQuienLoMando() {
		UUID id = guardar(", \"observaciones\": \"<b>Urgente</b>\"", item(mozzarella, 12));
		MvcTestResult r = mandar(id, "EMAIL");
		assertThat(r).hasStatusOk().bodyJson().extractingPath("$.enlace").isNull();
		Correo c = correos.getFirst();
		assertThat(c.direccion()).isEqualTo("lacteos@ejemplo.com");
		assertThat(c.responderA()).isEqualTo(ana + "@ejemplo.com");
		assertThat(c.asunto()).isEqualTo("Pedido de Donato Resto");
		assertThat(c.texto()).contains("• Queso mozzarella: 12 kg").doesNotContain("6.330");
		assertThat(c.html()).contains("&lt;b&gt;Urgente").contains("Lo envió Ana").doesNotContain("<b>", "%s", "<a ");
		sigueEn(id, "ENVIADO", "EMAIL");
		assertThat(ver("/pedidos/" + id)).bodyJson().extractingPath("$.enlace").isNull();
	}

	@Test
	void cp103SinTelefonoNiCorreo() {
		sql("update public.proveedores set telefono_whatsapp = null, email_pedidos = null where id = :id", sur);
		UUID id = guardar("", item(mozzarella, 12));
		esError(mandar(id, "WHATSAPP"), 409, ServicioPedidos.FALTA_TELEFONO, "telefono");
		esError(mandar(id, "EMAIL"), 409, ServicioPedidos.FALTA_CORREO, "email");
		sigueEn(id, "BORRADOR", null);
	}

	@Test
	void cp104FallaElCorreo() {
		UUID id = guardar("", item(mozzarella, 12));
		doThrow(new CorreoNoEnviado("caído", true)).when(canal).enviar(any());
		esError(mandar(id, "EMAIL"), 502, ServicioPedidos.CORREO_FALLIDO);
		when(canal.configurado()).thenReturn(false);
		esError(mandar(id, "EMAIL"), 502, ServicioPedidos.CORREO_FALLIDO);
		sigueEn(id, "BORRADOR", null);
		assertThat(mandar(id, "WHATSAPP")).hasStatusOk();
	}

	@Test
	void unDobleToqueMandaUnSoloCorreo() {
		UUID id = guardar("", item(mozzarella, 12));
		String cuerpo = envio("EMAIL", mensaje(id));
		List<Integer> estados = IntStream.range(0, 4)
			.mapToObj(i -> CompletableFuture
				.supplyAsync(() -> enviar("/pedidos/" + id + "/enviar", cuerpo).getResponse().getStatus()))
			.toList()
			.stream()
			.map(CompletableFuture::join)
			.sorted()
			.toList();
		assertThat(estados).containsExactly(200, 409, 409, 409);
		assertThat(correos).hasSize(1);
	}

	@Test
	void soloMandaElMensajeQueSeVio() {
		UUID id = guardar("", item(mozzarella, 12));
		String visto = mensaje(id);
		pedir(HttpMethod.PUT, "/pedidos/" + id, pedido("", item(mozzarella, 15)));
		esError(enviar("/pedidos/" + id + "/enviar", envio("EMAIL", visto)), 409, ServicioPedidos.CAMBIO, "mensaje");
		esError(enviar("/pedidos/" + id + "/enviar", "{}"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "canal");
		sql("update public.pedidos_proveedor set fecha_entrega = current_date - 2 where id = :id", id);
		esError(mandar(id, "EMAIL"), 400, ServicioPedidos.ENTREGA_INVALIDA, "entrega");
		assertThat(correos).isEmpty();
	}

	@Test
	void topeDiarioDeCorreos() {
		jdbc.sql("""
				insert into public.pedidos_proveedor (negocio_id, proveedor_id, creado_por, estado, canal_envio, fecha_envio)
				select :n, :p, :u, 'ENVIADO', 'EMAIL', case when i > 1 then now() else now() - interval '1 day' end
				from generate_series(1, 20) i""").param("n", resto).param("p", sur).param("u", ana).update();
		assertThat(mandar(guardar("", item(mozzarella, 1)), "EMAIL")).hasStatusOk();
		UUID otro = guardar("", item(mozzarella, 1));
		esError(mandar(otro, "EMAIL"), 429, ServicioPedidos.DEMASIADOS);
		assertThat(mandar(otro, "WHATSAPP")).hasStatusOk();
		// Los borradores van primero aunque sean viejos, y la lista tiene un límite.
		UUID borrador = guardar("", item(mozzarella, 1));
		sql("update public.pedidos_proveedor set created_at = now() - interval '90 days' where id = :id", borrador);
		assertThat(ver("/pedidos?proveedorId=" + sur)).bodyJson().extractingPath("$").asArray().hasSize(10);
		assertThat(ver("/pedidos?proveedorId=" + sur)).bodyJson()
			.extractingPath("$[0].id")
			.isEqualTo(borrador.toString());
	}

	@Test
	void unProveedorInactivoNoRecibePedidos() {
		UUID id = guardar("", item(mozzarella, 1));
		sql("update public.proveedores set activo = false where id = :id", sur);
		String inactivo = "«Lácteos del Sur S.R.L.» está inactivo. Activalo para hacerle un pedido.";
		esError(enviar("/pedidos", pedido("", item(mozzarella, 1))), 409, inactivo);
		esError(mandar(id, "WHATSAPP"), 409, inactivo);
	}

	private List<MvcTestResult> cambios(UUID id) {
		return List.of(sugerir(sur, null), enviar("/pedidos/calculo", pedido("", item(mozzarella, 1))),
				enviar("/pedidos", pedido("", item(mozzarella, 1))),
				pedir(HttpMethod.PUT, "/pedidos/" + id, pedido("", item(mozzarella, 1))),
				pedir(HttpMethod.DELETE, "/pedidos/" + id, null), enviar("/pedidos/" + id + "/enviar", envio("EMAIL", "x")),
				enviar("/pedidos/" + id + "/reabrir", ""));
	}

	@Test
	void cp113PlanBasicoSoloConsulta() {
		UUID id = guardar("", item(mozzarella, 1));
		sql("update public.negocios set plan = 'BASICO' where id = :id", resto);
		cambios(id).forEach(r -> esError(r, 403, NegocioActivo.PLAN_AVANZADO));
		sigueEn(id, "BORRADOR", null);
		assertThat(ver("/pedidos?proveedorId=" + sur)).bodyJson().extractingPath("$").asArray().hasSize(1);
	}

	@ParameterizedTest
	@CsvSource({ "ENCARGADO, 200", "COCINERO, 403" })
	void cp11PorRol(String rol, int estado) {
		UUID id = guardar("", item(mozzarella, 1));
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
		assertThat(ver("/pedidos/" + id)).hasStatus(estado);
		assertThat(ver("/pedidos?proveedorId=" + sur)).hasStatus(estado);
		assertThat(sugerir(sur, null)).hasStatus(estado);
		if (estado == 403) {
			cambios(id).forEach(r -> esError(r, 403, NegocioActivo.ROL_INSUFICIENTE));
		}
	}

	@Test
	void cp12OtroNegocio() {
		UUID id = guardar("", item(mozzarella, 1));
		UUID ajenoProveedor = sur;
		UUID ajenoInsumo = mozzarella;
		resto = crearNegocio();
		cambios(id).forEach(r -> assertThat(r).hasStatus(404));
		assertThat(ver("/pedidos/" + id)).hasStatus(404);
		assertThat(ver("/pedidos?proveedorId=" + ajenoProveedor)).hasStatus(404);
		assertThat(sugerir(null, ajenoInsumo)).hasStatus(404);
		sur = proveedor("Propio", "30-71234567-1");
		assertThat(enviar("/pedidos", pedido("", item(ajenoInsumo, 1)))).hasStatus(404);
		assertThat(jdbc.sql("select count(*) from public.pedidos_proveedor where negocio_id = :id")
			.param("id", resto)
			.query(Integer.class)
			.single()).isZero();
	}

	@Test
	void unPedidoGrandeEsRapido() {
		String[] items = IntStream.range(0, 200)
			.mapToObj(i -> item(insumo("Insumo " + i, "KG", "1", "5", "9", "100"), 2))
			.toArray(String[]::new);
		long inicio = System.nanoTime();
		UUID id = guardar("", items);
		assertThat(ver("/pedidos/" + id)).hasStatusOk();
		assertThat((System.nanoTime() - inicio) / 1_000_000).isLessThan(2000);
	}

}
