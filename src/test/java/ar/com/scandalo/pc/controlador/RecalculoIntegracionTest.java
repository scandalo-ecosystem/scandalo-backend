package ar.com.scandalo.pc.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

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
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Los platos se recalculan cuando cambia el precio de un insumo (CU-22, PC-4, CP-05.1, CP-06.1, R-02, RNF-01, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RecalculoIntegracionTest {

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

	/** «costo sugerido» como quedaron guardados. */
	private String guardado(UUID plato) {
		return jdbc.sql("select costo_base_calculado || ' ' || precio_venta_sugerido from public.platos where id = :p")
			.param("p", plato)
			.query(String.class)
			.single();
	}

	private List<String> historial(UUID plato) {
		return jdbc.sql("""
				select concat_ws(' ', costo_porcion, precio_carta, margen_real_pct) from public.historial_costos_plato
				where plato_id = :p order by fecha_registro""").param("p", plato).query(String.class).list();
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

	@Test
	void pc4ElEjemploDeDominio() {
		assertThat(guardado(pizza)).isEqualTo("2949.50 8427.14");

		assertThat(ajustar(queso, "8000")).hasStatus(204);

		assertThat(guardado(pizza)).isEqualTo("2999.50 8570.00");
		assertThat(pedir(HttpMethod.GET, "/platos/" + pizza, "")).bodyJson().isLenientlyEqualTo("""
				{"precioCarta": 8450.00, "margen": {"real": 64.50},
				 "costos": {"costo": 2999.50, "precioSugerido": 8570.00}}""");
		assertThat(historial(pizza)).containsExactly("2949.50", "2949.50 8450.00 65.09", "2999.50 8450.00 64.50");
		assertThat(jdbc.sql("""
				select costo_calculado_item from public.plato_items where plato_id = :p and ingrediente_id = :i""")
			.param("p", pizza)
			.param("i", queso)
			.query(String.class)
			.single()).isEqualTo("2000.00");
	}

	@Test
	void pc4ElMismoPrecioNoRecalcula() {
		assertThat(ajustar(queso, "7800")).hasStatus(204);
		assertThat(historial(pizza)).hasSize(2);
	}

	@Test
	void pc4RecalculaInactivosPorPorcionYElMismoInsumoDosVeces() {
		UUID tarta = plato("Tarta", 4, item(queso, "500", "G"), item(queso, "0.5", "KG"), item(queso, "1", "KG"));
		jdbc.sql("update public.platos set activo = false where id = :p").param("p", tarta).update();

		assertThat(ajustar(queso, "8000")).hasStatus(204);

		assertThat(guardado(tarta)).isEqualTo("16000.00 11428.57");
		assertThat(historial(tarta)).containsExactly("3900.00", "4000.00");
		assertThat(jdbc.sql("select costo_calculado_item::text from public.plato_items where plato_id = :p order by 1")
			.param("p", tarta)
			.query(String.class)
			.list()).containsExactly("4000.00", "4000.00", "8000.00");
	}

	@Test
	void pc4ModificarElInsumoTambienRecalcula() {
		assertThat(pedir(HttpMethod.PUT, "/ingredientes/" + queso, """
				{"nombre": "Queso mozzarella", "categoria": "LACTEOS", "unidad": "KG", "precio": 8000}"""))
			.hasStatus(204);
		assertThat(guardado(pizza)).startsWith("2999.50");
	}

	@Test
	void cp051y061ConfirmarYAnularUnaFacturaRecalculaUnaSolaVez() {
		UUID sal = insumo(resto, "Sal", null);
		UUID pan = plato("Pan", 1, item(sal, "0.1", "KG"), item(base, "1", "KG"));
		assertThat(guardado(pan)).isEqualTo("0.00 0.00");

		UUID id = factura("FACTURA", "MM-002154", renglon(queso, "8000"), renglon(base, "1000"), renglon(sal, "500"));

		assertThat(guardado(pizza)).startsWith("3000.00");
		assertThat(guardado(pan)).startsWith("1050.00");
		assertThat(historial(pizza)).hasSize(3);

		assertThat(anular(id)).hasStatus(204);
		assertThat(guardado(pizza)).isEqualTo("2949.50 8427.14");
		assertThat(historial(pizza)).hasSize(4).last().isEqualTo("2949.50 8450.00 65.09");
		// La sal volvió a quedar sin precio.
		assertThat(guardado(pan)).isEqualTo("0.00 0.00");
		assertThat(historial(pan)).containsExactly("1050.00");
		assertThat(pedir(HttpMethod.GET, "/platos/" + pan, "")).bodyJson().isLenientlyEqualTo("""
				{"margen": null, "variacion": null, "costos": {"costoPorPorcion": null, "precioSugerido": null}}""");
	}

	@Test
	void pc4UnRemitoNoCambiaPlatos() {
		factura("REMITO", "R-1", renglon(queso, "9000"));
		assertThat(historial(pizza)).hasSize(2);
	}

	@Test
	void pc4TodoONadaSiElCostoNoEntra() {
		UUID enorme = plato("Enorme", 1, item(queso, "9000", "KG"));

		MvcTestResult r = ajustar(queso, "900000000");

		assertThat(r).hasStatus(400).bodyJson().extractingPath("$.mensaje")
			.isEqualTo("Con ese precio, el costo de «Enorme» es demasiado grande. Revisá el precio.");
		assertThat(jdbc.sql("select costo_unitario_actual::text from public.ingredientes where id = :i")
			.param("i", queso)
			.query(String.class)
			.single()).isEqualTo("7800.00");
		assertThat(guardado(pizza)).startsWith("2949.50");
		assertThat(historial(enorme)).hasSize(1);
	}

	@Test
	void cp12OtroNegocioNoCambia() {
		UUID propio = resto;
		resto = negocio();
		UUID ajeno = insumo(resto, "Queso mozzarella", "7800");
		UUID otra = plato("Pizza mozzarella", 1, item(ajeno, "0.25", "KG"));
		assertThat(ajustar(queso, "8000")).hasStatus(404);
		assertThat(pedir(HttpMethod.POST, "/platos/afectados", "{\"insumos\": [\"" + queso + "\"]}")).bodyJson()
			.isLenientlyEqualTo("{\"total\": 0, \"nombres\": []}");

		resto = propio;
		assertThat(ajustar(queso, "8000")).hasStatus(204);
		assertThat(guardado(otra)).startsWith("1950.00");
	}

	@Test
	void pc4CambiosALaVezNoSeTrabanNiSePisan() {
		List<CompletableFuture<Integer>> pedidos = IntStream.range(0, 24).mapToObj(i -> CompletableFuture.supplyAsync(() -> {
			MvcTestResult r = switch (i % 3) {
				case 0 -> ajustar(queso, "80" + (10 + i));
				case 1 -> ajustar(base, "10" + (10 + i));
				default -> pedir(HttpMethod.PUT, "/platos/" + pizza,
						cuerpo("Pizza mozzarella", 1, item(base, "1", "KG"), item(queso, "0." + (10 + i), "KG")));
			};
			return r.getResponse().getStatus();
		})).toList();
		assertThat(pedidos).allSatisfy(p -> assertThat(p.join()).isBetween(200, 204));

		assertThat(jdbc.sql("""
				select p.costo_base_calculado = round(sum(i.cantidad_bruta * n.costo_unitario_actual), 2)
				from public.platos p join public.plato_items i on i.plato_id = p.id
				join public.ingredientes n on n.id = i.ingrediente_id where p.id = :p group by p.id""")
			.param("p", pizza)
			.query(Boolean.class)
			.single()).isTrue();
	}

	@Test
	void rnf01Recalcula200PlatosDe10IngredientesEnMenosDe5Segundos() {
		jdbc.sql("""
				with i as (insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				    select :n, 'Insumo ' || k, 'KG', 1000 from generate_series(1, 9) k returning id),
				p as (insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct,
				    precio_carta) select :n, 'Plato ' || k, 'PRINCIPALES', 2, 65, 2000 from generate_series(1, 200) k returning id)
				insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma)
				select p.id, t.id, 0.1, 'KG', 0 from p, (select id from i union all select :queso) t""")
			.param("n", resto)
			.param("queso", queso)
			.update();

		long inicio = System.nanoTime();
		assertThat(ajustar(queso, "8000")).hasStatus(204);
		assertThat(Duration.ofNanos(System.nanoTime() - inicio)).isLessThan(Duration.ofSeconds(5));

		assertThat(jdbc.sql("""
				select count(*) from public.platos p join public.historial_costos_plato h on h.plato_id = p.id
				where p.negocio_id = :n and p.costo_base_calculado = 1700 and h.costo_porcion = 850""")
			.param("n", resto)
			.query(Integer.class)
			.single()).isEqualTo(200);
		assertThat(jdbc.sql("""
				select count(*) from public.alertas where negocio_id = :n and tipo_alerta = 'MARGEN_EN_RIESGO'""")
			.param("n", resto)
			.query(Integer.class)
			.single()).isEqualTo(201);
	}

	@Test
	void pc4PlatosAfectados() {
		String pedido = "{\"insumos\": [\"%s\", \"%s\"]}".formatted(queso, base);
		assertThat(pedir(HttpMethod.POST, "/platos/afectados", pedido)).hasStatusOk().bodyJson()
			.isLenientlyEqualTo("{\"total\": 1, \"nombres\": [\"Pizza mozzarella\"]}");
		for (String nombre : List.of("Ñoquis", "arroz", "Zapallo", "Bife", "Ébano", "Canelones", "Dados", "Flan")) {
			plato(nombre, 1, item(queso, "1", "KG"));
		}
		assertThat(pedir(HttpMethod.POST, "/platos/afectados", pedido)).bodyJson().isLenientlyEqualTo("""
				{"total": 9, "nombres": ["arroz", "Bife", "Canelones", "Dados", "Ébano"]}""");
		assertThat(pedir(HttpMethod.POST, "/platos/afectados", "{}")).bodyJson()
			.isLenientlyEqualTo("{\"total\": 0, \"nombres\": []}");

		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n").param("n", resto).update();
		assertThat(pedir(HttpMethod.POST, "/platos/afectados", pedido)).hasStatus(403);
	}

	private void variacion(Double esperada, String... costoYDias) {
		jdbc.sql("delete from public.historial_costos_plato where plato_id = :p").param("p", pizza).update();
		for (String c : costoYDias) {
			jdbc.sql("""
					insert into public.historial_costos_plato (plato_id, costo_porcion, fecha_registro)
					values (:p, cast(:c as numeric), now() - make_interval(days => cast(:d as int)))""")
				.param("p", pizza)
				.param("c", c.split(" ")[0])
				.param("d", c.split(" ")[1])
				.update();
		}
		assertThat(pedir(HttpMethod.GET, "/platos/" + pizza, "")).bodyJson().extractingPath("$.variacion")
			.isEqualTo(esperada);
	}

	@Test
	void pc4VariacionDelCostoEn30Dias() {
		// Hoy cuesta 2.949,50.
		variacion(4.7, "1000 60", "2817.10 40", "2900 10", "2949.50 1");
		variacion(-5.0, "3104.74 20", "2949.50 1");
		variacion(0.0, "2949.50 45");
		variacion(0.0, "2949.50 2");
	}

}
