package ar.com.scandalo.pc.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import ar.com.scandalo.pc.servicio.ServicioVentas;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Ventas del día (CU-19, IN-5, IN-7, PC-1, AN-1, RNF-12, SG-8, CP-11, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class VentasIntegracionTest {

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

	private UUID queso;

	private UUID pizza;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = crearNegocio();
		queso = insumo("Queso", "KG", "12");
		pizza = plato("Pizza", 1);
		usa(pizza, queso, "0.25", "KG");
	}

	private UUID crearNegocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	/** {@code hay} null lo deja sin registrar. */
	private UUID insumo(String nombre, String unidad, String hay) {
		UUID id = jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, stock_minimo)
				values (:n, :nombre, :u, 10) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("u", unidad)
			.query(UUID.class)
			.single();
		if (hay != null) {
			assertThat(enviar("/ajustes", """
					{"ingredienteId": "%s", "tipo": "RECUENTO", "cantidad": %s, "unidad": "%s", "stockVisto": null}"""
				.formatted(id, hay, unidad))).hasStatusOk();
		}
		return id;
	}

	private UUID plato(String nombre, int porciones) {
		return jdbc.sql("""
				insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct)
				values (:n, :nombre, 'PRINCIPALES', :p, 65) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("p", porciones)
			.query(UUID.class)
			.single();
	}

	private void usa(UUID plato, UUID insumo, String cantidad, String unidad) {
		jdbc.sql("""
				insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma,
				    costo_calculado_item) values (:p, :i, :c, :u, 20, 0)""")
			.param("p", plato)
			.param("i", insumo)
			.param("c", new BigDecimal(cantidad))
			.param("u", unidad)
			.update();
	}

	private void sql(String sql, UUID id) {
		jdbc.sql(sql).param("id", id).update();
	}

	private MvcTestResult enviar(String ruta, String cuerpo) {
		return mvc.post()
			.uri(ruta)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private MvcTestResult ver(String ruta) {
		return mvc.get()
			.uri(ruta)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	private static String total(UUID plato, Object total, Object visto) {
		return "{\"platoId\": \"%s\", \"total\": %s, \"visto\": %s}".formatted(plato, total, visto);
	}

	private MvcTestResult guardar(LocalDate fecha, String... platos) {
		return enviar("/ventas", "{\"fecha\": \"%s\", \"platos\": [%s]}".formatted(fecha, String.join(",", platos)));
	}

	private MvcTestResult vender(UUID plato, Object total, Object visto) {
		return guardar(HOY, total(plato, total, visto));
	}

	/** «cantidad resultante» de cada venta, en orden, y comprueba que cada movimiento siga al anterior. */
	private List<String> salidas(UUID insumo) {
		assertThat(jdbc.sql("""
				select count(*) from (select stock_resultante - cantidad
				    - coalesce(lag(stock_resultante) over (order by fecha, id), 0) as salto
				    from public.movimientos_stock where ingrediente_id = :id) m where salto <> 0""")
			.param("id", insumo)
			.query(Integer.class)
			.single()).isZero();
		assertThat(jdbc.sql("""
				select i.stock_actual - coalesce((select sum(cantidad) from public.movimientos_stock
				    where ingrediente_id = i.id), 0) from public.ingredientes i where id = :id""")
			.param("id", insumo)
			.query(BigDecimal.class)
			.single()).isEqualByComparingTo("0");
		return jdbc.sql("""
				select trim_scale(cantidad) || ' ' || trim_scale(stock_resultante) from public.movimientos_stock
				where ingrediente_id = :id and tipo_movimiento = 'SALIDA_VENTA' order by fecha, id""")
			.param("id", insumo)
			.query(String.class)
			.list();
	}

	private List<Integer> anotado(UUID plato) {
		return jdbc.sql("select cantidad from public.ventas where plato_id = :id order by fecha")
			.param("id", plato)
			.query(Integer.class)
			.list();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje, Object... detalles) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
		assertThat(r).bodyJson()
			.extractingPath("$.detalles")
			.asArray()
			.containsExactly(java.util.Arrays.stream(detalles).map(String::valueOf).toArray());
	}

	@Test
	void cu19CierreDelDia() {
		assertThat(vender(pizza, 10, 0)).hasStatusOk()
			.bodyJson()
			.isStrictlyEqualTo("{\"enNegativo\": [], \"sinRegistrar\": []}");
		assertThat(salidas(queso)).containsExactly("-2.5 9.5");
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).bodyJson().isLenientlyEqualTo("""
				{"total": 2, "movimientos": [{"tipo": "SALIDA_VENTA", "cantidad": -2.500, "resultante": 9.500,
				 "usuario": "Ana", "comprobante": null, "venta": {"plato": "Pizza", "fecha": "%s"}},
				 {"motivo": "Stock inicial", "venta": null}]}""".formatted(HOY));
		assertThat(ver("/ventas")).hasStatusOk().bodyJson().isStrictlyEqualTo("""
				{"fecha": "%s", "hoy": "%s", "editable": true, "platos": [{"id": "%s", "nombre": "Pizza",
				 "categoria": "PRINCIPALES", "activo": true, "conReceta": true, "total": 10}]}"""
			.formatted(HOY, HOY, pizza));
	}

	@Test
	void in5RecetaDeVariasPorcionesYCantidadBruta() {
		UUID guiso = plato("Guiso", 4);
		usa(guiso, queso, "2", "KG");
		assertThat(vender(guiso, 3, 0)).hasStatusOk();
		assertThat(salidas(queso)).containsExactly("-1.5 10.5");
	}

	@Test
	void in7UnidadesYRedondeoRecienAlFinal() {
		UUID tarta = plato("Tarta", 3);
		usa(tarta, queso, "10", "G");
		assertThat(vender(tarta, 3, 0)).hasStatusOk();
		assertThat(vender(tarta, 4, 3)).hasStatusOk();
		assertThat(salidas(queso)).containsExactly("-0.01 11.99", "-0.003 11.987");
	}

	@Test
	void in5LoQueSeRedondeaACeroNoEsUnMovimiento() {
		UUID te = plato("Té", 1);
		usa(te, queso, "0.1", "G");
		assertThat(vender(te, 1, 0)).hasStatusOk();
		assertThat(salidas(queso)).isEmpty();
		assertThat(anotado(te)).containsExactly(1);
	}

	@Test
	void in5VariosPlatosConElMismoInsumo() {
		UUID milanesa = plato("Milanesa", 1);
		usa(milanesa, queso, "0.1", "KG");
		assertThat(guardar(HOY, total(pizza, 4, 0), total(milanesa, 10, 0))).hasStatusOk();
		assertThat(salidas(queso)).containsExactly("-1 11", "-1 10");
	}

	@Test
	void in5SeVuelveACargarYSeCorrige() {
		assertThat(vender(pizza, 10, 0)).hasStatusOk();
		assertThat(vender(pizza, 25, 10)).hasStatusOk();
		assertThat(vender(pizza, 5, 25)).hasStatusOk();
		assertThat(salidas(queso)).containsExactly("-2.5 9.5", "-3.75 5.75", "5 10.75");
		assertThat(anotado(pizza)).containsExactly(5);
	}

	@Test
	void in5LlevarACeroDevuelveLoQueDescontoAunqueCambieLaReceta() {
		UUID salsa = insumo("Salsa", "L", "5");
		assertThat(vender(pizza, 7, 0)).hasStatusOk();
		sql("delete from public.plato_items where plato_id = :id", pizza);
		usa(pizza, salsa, "1", "L");
		assertThat(vender(pizza, 0, 7)).hasStatusOk();
		assertThat(salidas(queso)).containsExactly("-1.75 10.25", "1.75 12");
		assertThat(salidas(salsa)).isEmpty();
		// Queda la fila en 0, y se puede volver a cargar con la receta nueva.
		assertThat(vender(pizza, 2, 0)).hasStatusOk();
		assertThat(salidas(salsa)).containsExactly("-2 3");
	}

	@Test
	void in5SiOtraPersonaCambioElTotalNoSeGuardaNada() {
		UUID milanesa = plato("Milanesa", 1);
		usa(milanesa, queso, "1", "KG");
		assertThat(vender(pizza, 10, 0)).hasStatusOk();
		esError(guardar(HOY, total(milanesa, 1, 0), total(pizza, 12, 0)), 409, ServicioVentas.CAMBIARON, pizza, 10);
		assertThat(salidas(queso)).hasSize(1);
		assertThat(anotado(milanesa)).isEmpty();
	}

	@Test
	void in5LaMismaCargaDosVecesDescuentaUnaSola() {
		List<CompletableFuture<Integer>> pedidos = IntStream.range(0, 2)
			.mapToObj(i -> CompletableFuture.supplyAsync(() -> vender(pizza, 4, 0).getResponse().getStatus()))
			.toList();
		assertThat(pedidos.stream().map(CompletableFuture::join)).containsExactlyInAnyOrder(200, 409);
		assertThat(salidas(queso)).containsExactly("-1 11");
	}

	@Test
	void in5SinCambiosNoMueveNada() {
		assertThat(vender(pizza, 0, 0)).hasStatusOk();
		assertThat(anotado(pizza)).isEmpty();
		assertThat(salidas(queso)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "-1", "1.5", "100000", "null", "1e-999999999" })
	void in5CantidadesInvalidas(String cantidad) {
		esError(vender(pizza, cantidad, 0), 400, ServicioVentas.CANTIDAD_INVALIDA, pizza);
		assertThat(salidas(queso)).isEmpty();
	}

	@Test
	void in5DatosQueFaltanORepetidos() {
		esError(guardar(HOY), 400, ManejadorDeErrores.DATOS_INVALIDOS, "platos");
		esError(guardar(HOY, "null"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "platos");
		esError(guardar(HOY, "{\"total\": 1, \"visto\": 0}"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "platos");
		esError(vender(pizza, 1, "null"), 400, ManejadorDeErrores.DATOS_INVALIDOS, "platos");
		esError(guardar(HOY, total(pizza, 1, 0), total(pizza, 2, 0)), 400, ManejadorDeErrores.DATOS_INVALIDOS,
				"platos");
		esError(enviar("/ventas", "{\"fecha\": \"%s\"}".formatted(HOY)), 400, ManejadorDeErrores.DATOS_INVALIDOS,
				"platos");
		esError(enviar("/ventas", "{\"platos\": [%s]}".formatted(total(pizza, 1, 0))), 400,
				ServicioVentas.DIA_INVALIDO, "fecha");
	}

	@Test
	void in5SiNoEntraEnLaColumnaNoSeGuardaNada() {
		UUID banquete = plato("Banquete", 1);
		usa(banquete, queso, "999999", "KG");
		esError(guardar(HOY, total(pizza, 1, 0), total(banquete, 99_999, 0)), 400, ServicioStock.STOCK_EXCEDIDO,
				"platos");
		assertThat(anotado(pizza)).isEmpty();
		assertThat(salidas(queso)).isEmpty();
	}

	@Test
	void in5DiasAnteriores() {
		LocalDate antes = HOY.minusDays(7);
		assertThat(guardar(antes, total(pizza, 4, 0))).hasStatusOk();
		assertThat(vender(pizza, 2, 0)).hasStatusOk();
		assertThat(anotado(pizza)).containsExactly(4, 2);
		esError(guardar(HOY.minusDays(8), total(pizza, 1, 0)), 400, ServicioVentas.DIA_INVALIDO, "fecha");
		esError(guardar(HOY.plusDays(1), total(pizza, 1, 0)), 400, ServicioVentas.DIA_INVALIDO, "fecha");
		assertThat(ver("/ventas?fecha=" + antes)).bodyJson().extractingPath("$.platos[0].total").isEqualTo(4);
		assertThat(ver("/ventas?fecha=" + HOY.minusDays(8))).bodyJson()
			.isLenientlyEqualTo("{\"editable\": false, \"platos\": []}");
		esError(ver("/ventas?fecha=" + HOY.plusDays(1)), 400, ServicioVentas.DIA_INVALIDO, "fecha");
	}

	@Test
	void pc1PlatosQueSeOfrecen() {
		UUID flan = plato("Flan", 1);
		assertThat(vender(pizza, 2, 0)).hasStatusOk();
		sql("update public.platos set activo = false where negocio_id = :id", resto);
		assertThat(ver("/ventas")).bodyJson().extractingPath("$.platos[*].nombre").asArray().containsExactly("Pizza");
		assertThat(vender(pizza, 1, 2)).hasStatusOk();
		esError(vender(flan, 1, 0), 409, "«Flan» está inactivo. Activalo para anotar sus ventas.");
	}

	@Test
	void pc1PlatoSinReceta() {
		UUID flan = plato("Flan", 1);
		assertThat(vender(flan, 3, 0)).hasStatusOk();
		assertThat(anotado(flan)).containsExactly(3);
		assertThat(ver("/ventas")).bodyJson().extractingPath("$.platos[0].conReceta").isEqualTo(false);
	}

	@Test
	void in5AvisosDeNegativosYSinRegistrar() {
		UUID oregano = insumo("Orégano", "KG", null);
		usa(pizza, oregano, "5", "G");
		assertThat(vender(pizza, 50, 0)).hasStatusOk()
			.bodyJson()
			.isStrictlyEqualTo("{\"enNegativo\": [\"Queso\"], \"sinRegistrar\": [\"Orégano\"]}");
		assertThat(salidas(queso)).containsExactly("-12.5 -0.5");
		assertThat(salidas(oregano)).isEmpty();
		// Si después se cuenta, corregir la venta no le suma lo que nunca descontó.
		assertThat(enviar("/ajustes", """
				{"ingredienteId": "%s", "tipo": "RECUENTO", "cantidad": 1, "unidad": "KG", "stockVisto": null}"""
			.formatted(oregano))).hasStatusOk();
		assertThat(vender(pizza, 0, 50)).hasStatusOk();
		assertThat(salidas(oregano)).isEmpty();
		assertThat(salidas(queso)).last().isEqualTo("12.5 12");
	}

	@Test
	void in5SoloInsumosSinRegistrar() {
		UUID flan = plato("Flan", 1);
		usa(flan, insumo("Huevos", "UNIDAD", null), "2", "UNIDAD");
		assertThat(vender(flan, 3, 0)).bodyJson()
			.isStrictlyEqualTo("{\"enNegativo\": [], \"sinRegistrar\": [\"Huevos\"]}");
	}

	@Test
	void an1StockBajo() {
		assertThat(vender(pizza, 12, 0)).hasStatusOk();
		assertThat(jdbc.sql("select mensaje from public.alertas where negocio_id = :n and tipo_alerta = 'STOCK_BAJO'")
			.param("n", resto)
			.query(String.class)
			.list()).containsExactly("Quedan 9 kg y el mínimo es 10 kg.");
	}

	@Test
	void cp11ElEncargadoPuedeYElCocineroNo() {
		String rol = "update public.usuario_negocios set rol = '%s' where negocio_id = :id";
		sql(rol.formatted("ENCARGADO"), resto);
		assertThat(vender(pizza, 1, 0)).hasStatusOk();
		sql(rol.formatted("COCINERO"), resto);
		assertThat(vender(pizza, 2, 1)).hasStatus(403);
		assertThat(ver("/ventas")).hasStatus(403);
		assertThat(ver("/ingredientes/" + queso + "/movimientos")).bodyJson()
			.extractingPath("$.movimientos[0].venta")
			.isNull();
	}

	@Test
	void sg8ConPlanBasicoSoloSeConsulta() {
		plato("Flan", 1);
		assertThat(vender(pizza, 2, 0)).hasStatusOk();
		sql("update public.negocios set plan = 'BASICO' where id = :id", resto);
		esError(vender(pizza, 3, 2), 403, NegocioActivo.PLAN_AVANZADO);
		assertThat(ver("/ventas")).hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("{\"editable\": false, \"platos\": [{\"nombre\": \"Pizza\", \"total\": 2}]}");
	}

	@Test
	void cp12PlatoDeOtroNegocio() {
		resto = crearNegocio();
		assertThat(vender(pizza, 1, 0)).hasStatus(404);
		assertThat(ver("/ventas")).bodyJson().extractingPath("$.platos").asArray().isEmpty();
		assertThat(salidas(queso)).isEmpty();
	}

	@Test
	void pc1UnPlatoConVentasNoSeElimina() {
		assertThat(vender(pizza, 1, 0)).hasStatusOk();
		assertThat(mvc.delete()
			.uri("/platos/" + pizza)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())).hasStatus(409);
	}

	/** Platos que comparten insumos en distinto orden, con mermas en el medio. */
	@Test
	void in5CargasALaVezNoSeTraban() {
		UUID salsa = insumo("Salsa", "KG", "100");
		UUID milanesa = plato("Milanesa", 1);
		usa(milanesa, salsa, "0.1", "KG");
		usa(milanesa, queso, "0.1", "KG");
		usa(pizza, salsa, "0.1", "KG");
		List<CompletableFuture<MvcTestResult>> pedidos = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			LocalDate dia = HOY.minusDays(i % 4);
			UUID plato = i < 4 ? pizza : milanesa;
			pedidos.add(CompletableFuture.supplyAsync(() -> guardar(dia, total(plato, 1, 0))));
			pedidos.add(CompletableFuture.supplyAsync(() -> enviar("/ajustes", """
					{"ingredienteId": "%s", "tipo": "RECUENTO", "cantidad": 50, "unidad": "KG", "stockVisto": 100}"""
				.formatted(salsa))));
		}
		assertThat(pedidos).allSatisfy(p -> assertThat(p.join().getResponse().getStatus()).isIn(200, 409));
		assertThat(salidas(salsa)).hasSize(8);
		assertThat(salidas(queso)).hasSize(8);
	}

	@Test
	void rnf01CierraUnDiaDe200PlatosEnMenosDe2Segundos() {
		jdbc.sql("""
				with i as (insert into public.ingredientes (negocio_id, nombre, unidad_medida, stock_actual)
				    select :n, 'Insumo ' || k, 'KG', 1000 from generate_series(1, 50) k returning id, nombre),
				m as (insert into public.movimientos_stock (negocio_id, ingrediente_id, tipo_movimiento, cantidad,
				    stock_resultante, motivo) select :n, id, 'AJUSTE_RECUENTO', 1000, 1000, 'Stock inicial' from i),
				p as (insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones,
				    margen_objetivo_pct) select :n, 'Plato ' || k, 'PRINCIPALES', 2, 65
				    from generate_series(1, 200) k returning id, nombre)
				insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma,
				    costo_calculado_item)
				select p.id, i.id, 0.1, 'KG', 0, 0 from p cross join i
				where (substr(p.nombre, 7)::int + substr(i.nombre, 8)::int) % 5 = 0""").param("n", resto).update();
		String todos = jdbc.sql("select id from public.platos where negocio_id = :n and nombre like 'Plato %'")
			.param("n", resto)
			.query(UUID.class)
			.list()
			.stream()
			.map(id -> total(id, 5, 0))
			.collect(Collectors.joining(","));
		long inicio = System.nanoTime();
		assertThat(guardar(HOY, todos)).hasStatusOk();
		assertThat(ver("/ventas")).hasStatusOk();
		assertThat(Duration.ofNanos(System.nanoTime() - inicio)).isLessThan(Duration.ofSeconds(2));
		assertThat(jdbc.sql("""
				select count(*) from public.movimientos_stock where negocio_id = :n
				and tipo_movimiento = 'SALIDA_VENTA'""").param("n", resto).query(Integer.class).single()).isEqualTo(2000);
		salidas(jdbc.sql("select id from public.ingredientes where negocio_id = :n and nombre = 'Insumo 1'")
			.param("n", resto)
			.query(UUID.class)
			.single());
	}

}
