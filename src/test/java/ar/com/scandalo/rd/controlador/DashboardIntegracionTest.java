package ar.com.scandalo.rd.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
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

/** Dashboard del Dueño y del Encargado (CU-29, RD-1, CP-11, CP-12, RNF-01). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class DashboardIntegracionTest {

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

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio(ana);
	}

	private UUID negocio(UUID dueno) {
		return negocios.crearConDueno(dueno, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private MvcTestResult ver(UUID negocio, String filtros) {
		return mvc.get()
			.uri("/dashboard" + filtros)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, negocio.toString())
			.exchange();
	}

	private MvcTestResult ver() {
		return ver(resto, "");
	}

	private void contiene(String json) {
		assertThat(ver()).hasStatusOk().bodyJson().isLenientlyEqualTo(json);
	}

	private UUID insumo(String nombre, String precio) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				values (:n, :nombre, 'KG', cast(:p as numeric)) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("p", precio)
			.query(UUID.class)
			.single();
	}

	private void precio(UUID insumo, String precio, int hace, boolean anulado) {
		jdbc.sql("""
				insert into public.historial_precios (ingrediente_id, precio_unitario, origen, usuario_id, anulado,
				    fecha_registro)
				values (:i, cast(:p as numeric), 'AJUSTE_MANUAL', :u, :a, now() - make_interval(days => :d))""")
			.param("i", insumo)
			.param("p", precio)
			.param("u", ana)
			.param("a", anulado)
			.param("d", hace)
			.update();
	}

	/** Usa un kilo del insumo, así cuesta lo que él; con {@code precio} null no tiene precio de carta. */
	private UUID plato(String nombre, UUID insumo, String precio, int objetivo) {
		return jdbc.sql("""
				with p as (insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones,
				    margen_objetivo_pct, precio_carta, costo_base_calculado)
				    select :n, :nombre, 'PRINCIPALES', 1, :o, cast(:p as numeric), costo_unitario_actual
				    from public.ingredientes where id = :i returning id),
				t as (insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma)
				    select id, :i, 1, 'KG', 0 from p)
				select id from p""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("o", objetivo)
			.param("p", precio)
			.param("i", insumo)
			.query(UUID.class)
			.single();
	}

	private void costo(UUID plato, String costo, String precio, int hace) {
		jdbc.sql("""
				insert into public.historial_costos_plato (plato_id, costo_porcion, precio_carta, fecha_registro)
				values (:p, cast(:c as numeric), cast(:v as numeric), now() - make_interval(days => :d))""")
			.param("p", plato)
			.param("c", costo)
			.param("v", precio)
			.param("d", hace)
			.update();
	}

	private void alerta(String tipo, String titulo, int hace, boolean resuelta) {
		jdbc.sql("""
				insert into public.alertas (negocio_id, tipo_alerta, nivel_severidad, titulo, mensaje, entidad_tipo,
				    entidad_id, resuelta, created_at)
				values (:n, :t, 'INFO', :titulo, 'Mensaje', :e, gen_random_uuid(), :r, now() - make_interval(days => :d))""")
			.param("n", resto)
			.param("t", tipo)
			.param("titulo", titulo)
			.param("e", tipo.equals("MARGEN_EN_RIESGO") ? "PLATO" : "INGREDIENTE")
			.param("r", resuelta)
			.param("d", hace)
			.update();
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	@Test
	void rd1IndicadoresYSuVariacion() {
		UUID milanesa = plato("Milanesa", insumo("Carne", "3000"), "10000", 60);
		UUID bife = plato("Bife", insumo("Lomo", "5000"), "12500", 60);
		String indicadores = """
				{"indicadores": {"costo": {"valor": 4000.00, "variacion": %s}, "foodCost": {"valor": 35.0, "variacion": %s},
				 "precio": {"valor": 11250.00, "variacion": %s}, "platos": {"valor": 2, "variacion": %s}}}""";
		costo(milanesa, "3000", "10000", 7);
		contiene(indicadores.formatted("null", "null", "null", "null"));

		costo(milanesa, "9999", "10000", 60);
		costo(milanesa, "2500", "10000", 31);
		contiene(indicadores.formatted("60.0", "10.0", "12.5", "1"));

		costo(bife, "5500", "12500", 45);
		contiene(indicadores.formatted("0.0", "0.5", "0.0", "0"));
	}

	@Test
	void rd1PlatosQueNoCuentan() {
		UUID carne = insumo("Carne", "3000");
		plato("Milanesa", carne, "10000", 60);
		plato("Sin precio", carne, null, 60);
		UUID inactivo = plato("Inactivo", carne, "99000", 60);
		costo(inactivo, "3000", "99000", 60);
		jdbc.sql("update public.platos set activo = false where id = :i").param("i", inactivo).update();
		jdbc.sql("""
				insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct,
				    precio_carta) values (:n, 'Sin receta', 'PRINCIPALES', 1, 60, 500)""").param("n", resto).update();

		contiene("""
				{"indicadores": {"platos": {"valor": 1, "variacion": null}, "precio": {"valor": 10000.00}},
				 "mejores": [{"nombre": "Milanesa", "foto": null, "costo": 3000.00, "precio": 10000.00,
				   "margen": {"real": 70.00, "foodCost": 30.00, "nivel": "EN_RANGO"}}]}""");
	}

	@Test
	void rd1EvolucionPorPeriodoYSinPreciosAnulados() {
		UUID queso = insumo("Queso", "1100");
		precio(queso, "800", 60, false);
		precio(queso, "1000", 40, false);
		precio(queso, "1100", 10, false);
		precio(queso, "5000", 5, true);
		precio(insumo("Sal", "500"), "500", 100, false);
		insumo("Sin precio", "0");

		assertThat(ver()).bodyJson().extractingPath("$.evolucion[*].variacion").asArray().containsExactly(0.0, 5.0, 5.0);
		assertThat(ver(resto, "?dias=90")).bodyJson()
			.extractingPath("$.evolucion[*].variacion")
			.asArray()
			.containsExactly(0.0, 12.5, 18.8, 18.8);
	}

	@ParameterizedTest
	@ValueSource(strings = { "31", "0", "-30", "treinta" })
	void rd1PeriodoInvalido(String dias) {
		assertThat(ver(resto, "?dias=" + dias)).hasStatus(400);
	}

	@Test
	void rd1MejoresMargenes() {
		UUID carne = insumo("Carne", "1000");
		for (String precio : new String[] { "2000", "5000", "3000", "10000", "4000", "2500" }) {
			plato("A " + precio, carne, precio, 40);
		}
		assertThat(ver()).bodyJson()
			.extractingPath("$.mejores[*].nombre")
			.asArray()
			.containsExactly("A 10000", "A 5000", "A 4000", "A 3000");
	}

	@Test
	void rd1UltimasAlertasSegunElRol() {
		alerta("MARGEN_EN_RIESGO", "Margen", 1, false);
		alerta("AUMENTO_PRECIO", "Uno", 2, false);
		alerta("AUMENTO_PRECIO", "Resuelta", 2, true);
		alerta("STOCK_BAJO", "Dos", 3, false);
		alerta("AUMENTO_PRECIO", "Tres", 4, false);

		assertThat(ver()).bodyJson().extractingPath("$.alertas[*].titulo").asArray().containsExactly("Margen", "Uno", "Dos");
		rol("ENCARGADO");
		assertThat(ver()).bodyJson().extractingPath("$.alertas[*].titulo").asArray().containsExactly("Uno", "Dos", "Tres");
		assertThat(jdbc.sql("select count(*) from public.alertas where negocio_id = :n and leida")
			.param("n", resto)
			.query(Integer.class)
			.single()).isZero();
	}

	@Test
	void rd1PreciosRecomendadosSoloParaElDueno() {
		plato("Ravioles", insumo("Ricota", "4560"), "14000", 70);
		plato("Bife", insumo("Lomo", "5000"), "10000", 70);
		plato("Ñoquis", insumo("Papa", "3000"), "10000", 70);

		assertThat(ver()).bodyJson().extractingPath("$.precios[*].nombre").asArray().containsExactly("Bife", "Ravioles");
		assertThat(ver()).bodyJson().extractingPath("$.precios[1].precioSugerido").asNumber().isEqualTo(15200.0);
		assertThat(ver()).bodyJson().extractingPath("$.precios[1].margenObjetivo").asNumber().isEqualTo(70.0);

		rol("ENCARGADO");
		assertThat(ver()).bodyJson().extractingPath("$.precios").asArray().isEmpty();
	}

	@Test
	void rd1InsumosQueAumentaron() {
		UUID queso = insumo("Queso", "1140");
		precio(queso, "1000", 40, false);
		precio(queso, "1140", 3, false);
		plato("Pizza", queso, "5000", 60);
		plato("Fugazzeta", queso, "5000", 60);
		UUID inactivo = plato("Viejo", queso, "5000", 60);
		jdbc.sql("update public.platos set activo = false where id = :i").param("i", inactivo).update();
		UUID sinUso = insumo("Aceite", "2000");
		precio(sinUso, "1000", 40, false);
		precio(sinUso, "2000", 3, false);
		UUID poco = insumo("Harina", "1049");
		precio(poco, "1000", 40, false);
		precio(poco, "1049", 3, false);
		plato("Pan", poco, "5000", 60);
		UUID viejo = insumo("Tomate", "2000");
		precio(viejo, "1000", 60, false);
		precio(viejo, "2000", 35, false);
		plato("Salsa", viejo, "9000", 60);
		UUID justo = insumo("Huevo", "105");
		precio(justo, "100", 20, false);
		precio(justo, "105", 3, false);
		plato("Omelette", justo, "5000", 60);

		rol("ENCARGADO");
		String esperado = """
				{"aumentos": [{"nombre": "Queso", "variacion": 14.0, "platos": 2}, {"nombre": "Huevo", "variacion": 5.0,
				 "platos": 1}]}""";
		contiene(esperado);
		assertThat(ver(resto, "?dias=365")).bodyJson().isLenientlyEqualTo(esperado);
	}

	@Test
	void sg8StockBajoSoloEnElPlanAvanzado() {
		jdbc.sql("""
				with i as (insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual,
				    stock_actual, stock_minimo) select :n, 'Insumo ' || k, 'KG', 1, k, 3 from generate_series(1, 4) k
				    returning id)
				insert into public.movimientos_stock (negocio_id, ingrediente_id, tipo_movimiento, cantidad, stock_resultante,
				    motivo, usuario_id)
				select :n, id, 'AJUSTE_RECUENTO', 1, 1, 'Stock inicial', :u from i""").param("n", resto).param("u", ana).update();
		contiene("{\"stockBajo\": 2}");
		jdbc.sql("update public.negocios set plan = 'BASICO' where id = :n").param("n", resto).update();
		contiene("{\"stockBajo\": null}");
	}

	@Test
	void cu29NegocioSinDatos() {
		contiene("""
				{"conInsumos": false, "conPlatos": false, "indicadores": {"costo": {"valor": null, "variacion": null},
				 "platos": {"valor": 0, "variacion": null}}, "evolucion": [], "alertas": [], "mejores": [], "precios": [],
				 "aumentos": []}""");
		precio(insumo("Queso", "1000"), "1000", 1, false);
		contiene("{\"conInsumos\": true, \"conPlatos\": false}");
	}

	@Test
	void cp12SoloLosDatosDelNegocioActivo() {
		UUID queso = insumo("Queso", "2000");
		precio(queso, "1000", 40, false);
		precio(queso, "2000", 3, false);
		costo(plato("Pizza", queso, "5000", 90), "1000", "5000", 40);
		alerta("AUMENTO_PRECIO", "Uno", 2, false);
		assertThat(ver(negocio(ana), "")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"conInsumos": false, "conPlatos": false, "indicadores": {"platos": {"valor": 0, "variacion": null}},
				 "evolucion": [], "alertas": [], "mejores": [], "precios": [], "aumentos": [], "stockBajo": 0}""");

		UUID otro = UUID.randomUUID();
		usuarios.insertar(otro, otro + "@ejemplo.com", "Otro", Instant.now());
		assertThat(ver(negocio(otro), "")).hasStatus(403);
	}

	@Test
	void cp11ElCocineroNoLoVe() {
		rol("COCINERO");
		assertThat(ver()).hasStatus(403);
	}

	@Test
	void rnf01Con200PlatosYUnAnoDeHistorialEnMenosDe2Segundos() {
		jdbc.sql("""
				with i as (insert into public.ingredientes (negocio_id, nombre, unidad_medida, costo_unitario_actual)
				    select :n, 'Insumo ' || k, 'KG', 1000 + k from generate_series(1, 200) k returning id),
				h as (insert into public.historial_precios (ingrediente_id, precio_unitario, origen, usuario_id, fecha_registro)
				    select id, 1000 + s * 20, 'AJUSTE_MANUAL', :u, now() - make_interval(days => 364 - s * 7)
				    from i, generate_series(0, 52) s),
				p as (insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct,
				    precio_carta, costo_base_calculado)
				    select :n, 'Plato ' || k, 'PRINCIPALES', 1, 65, 2000 + k, 1000 from generate_series(1, 200) k returning id),
				c as (insert into public.historial_costos_plato (plato_id, costo_porcion, precio_carta, fecha_registro)
				    select id, 1000, 2000, now() - make_interval(days => s) from p, generate_series(0, 364) s)
				insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma)
				select p.id, t.id, 0.1, 'KG', 0 from p, (select id from i limit 10) t""")
			.param("n", resto)
			.param("u", ana)
			.update();

		long inicio = System.nanoTime();
		MvcTestResult respuesta = ver(resto, "?dias=365");
		Duration tardo = Duration.ofNanos(System.nanoTime() - inicio);
		assertThat(respuesta).hasStatusOk().bodyJson().extractingPath("$.precios").asArray().hasSize(200);
		assertThat(tardo).isLessThan(Duration.ofSeconds(2));
	}

}
