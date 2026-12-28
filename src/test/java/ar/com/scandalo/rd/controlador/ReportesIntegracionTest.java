package ar.com.scandalo.rd.controlador;

import static java.util.Arrays.asList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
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

/** Reportes del plan avanzado (CU-30, RD-2, RD-3, CP-11, CP-12, RNF-01). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ReportesIntegracionTest {

	private static final ZoneId ZONA = ZoneId.of("America/Argentina/Buenos_Aires");

	private static final String PLATOS = "/costos-margenes";

	private static final String INSUMOS = "/precios-insumos";

	private static final String COMPRAS = "/compras-proveedor";

	private static final String ANTERIOR = "?periodo=mes-anterior";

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

	/** Día 1 del mes anterior. */
	private LocalDate mes;

	private int numero;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
		mes = LocalDate.now(ZONA).withDayOfMonth(1).minusMonths(1);
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private MvcTestResult ver(UUID negocio, String camino) {
		return mvc.get()
			.uri("/reportes" + camino)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, negocio.toString())
			.exchange();
	}

	private void contiene(String camino, String json) {
		assertThat(ver(resto, camino)).hasStatusOk().bodyJson().isLenientlyEqualTo(json);
	}

	/** Las hojas del Excel, leídas con otra biblioteca; los números y las fechas, sin su formato. */
	private Map<String, List<List<Object>>> excel(UUID negocio, String camino) {
		MvcTestResult r = ver(negocio, camino + (camino.contains("?") ? "&" : "?") + "formato=xlsx");
		assertThat(r).hasStatusOk();
		Map<String, List<List<Object>>> hojas = new LinkedHashMap<>();
		try (XSSFWorkbook libro = new XSSFWorkbook(
				new ByteArrayInputStream(r.getResponse().getContentAsByteArray()))) {
			for (Sheet hoja : libro) {
				List<List<Object>> filas = new ArrayList<>();
				for (Row fila : hoja) {
					List<Object> celdas = new ArrayList<>();
					for (int c = 0; c < fila.getLastCellNum(); c++) {
						celdas.add(valor(fila.getCell(c)));
					}
					while (!celdas.isEmpty() && celdas.getLast() == null) {
						celdas.removeLast();
					}
					filas.add(celdas);
				}
				hojas.put(hoja.getSheetName(), filas);
			}
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return hojas;
	}

	private static Object valor(Cell celda) {
		if (celda == null) {
			return null;
		}
		return switch (celda.getCellType()) {
			case STRING -> celda.getStringCellValue();
			case NUMERIC -> DateUtil.isCellDateFormatted(celda) ? celda.getLocalDateTimeCellValue()
					: (Object) celda.getNumericCellValue();
			case BLANK -> null;
			default -> throw new IllegalStateException("Celda inesperada: " + celda.getCellType());
		};
	}

	private String dia(LocalDate dia) {
		return dia.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"));
	}

	private UUID insumo(String nombre, String unidad) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida) values (:n, :nombre, :u)
				returning id""").param("n", resto).param("nombre", nombre).param("u", unidad).query(UUID.class).single();
	}

	private void precio(UUID insumo, String precio, LocalDate dia, boolean anulado) {
		jdbc.sql("""
				insert into public.historial_precios (ingrediente_id, precio_unitario, origen, usuario_id, anulado,
				    fecha_registro) values (:i, cast(:p as numeric), 'AJUSTE_MANUAL', :u, :a, :f)""")
			.param("i", insumo)
			.param("p", precio)
			.param("u", ana)
			.param("a", anulado)
			.param("f", mediodia(dia))
			.update();
	}

	private static OffsetDateTime mediodia(LocalDate dia) {
		return dia.atTime(12, 0).atZone(ZONA).toInstant().atOffset(ZoneOffset.UTC);
	}

	private UUID plato(String nombre) {
		return jdbc.sql("""
				insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct)
				values (:n, :nombre, 'PRINCIPALES', 1, 65) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.query(UUID.class)
			.single();
	}

	private void costo(UUID plato, String costo, String margen, LocalDate dia) {
		jdbc.sql("""
				insert into public.historial_costos_plato (plato_id, costo_porcion, margen_real_pct, fecha_registro)
				values (:p, cast(:c as numeric), cast(:m as numeric), :f)""")
			.param("p", plato)
			.param("c", costo)
			.param("m", margen)
			.param("f", mediodia(dia))
			.update();
	}

	private UUID proveedor(String nombre) {
		return jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit) values (:n, :nombre, :c) returning id""")
			.param("n", resto)
			.param("nombre", nombre)
			.param("c", "30-" + (10000000 + ++numero) + "-1")
			.query(UUID.class)
			.single();
	}

	private UUID comprobante(UUID proveedor, String tipo, String estado, String total, LocalDate dia) {
		return jdbc.sql("""
				insert into public.comprobantes (negocio_id, proveedor_id, tipo, estado, origen, numero_comprobante,
				    monto_total, fecha_emision, confirmado_por, confirmado_at)
				values (:n, :p, :t, :e, 'MANUAL', :num, cast(:total as numeric), :f, :u, clock_timestamp()) returning id""")
			.param("n", resto)
			.param("p", proveedor)
			.param("t", tipo)
			.param("e", estado)
			.param("num", "A-" + ++numero)
			.param("total", total)
			.param("f", dia)
			.param("u", ana)
			.query(UUID.class)
			.single();
	}

	private UUID factura(UUID proveedor, String total, LocalDate dia) {
		return comprobante(proveedor, "FACTURA", "CONFIRMADO", total, dia);
	}

	private void item(UUID comprobante, UUID insumo, String cantidad, String unidad, String precio, String subtotal) {
		jdbc.sql("""
				insert into public.comprobante_items (comprobante_id, ingrediente_id, descripcion, cantidad, unidad,
				    precio_unitario, subtotal)
				values (:c, :i, 'Ítem', cast(:q as numeric), :un, cast(:p as numeric), cast(:s as numeric))""")
			.param("c", comprobante)
			.param("i", insumo)
			.param("q", cantidad)
			.param("un", unidad)
			.param("p", precio)
			.param("s", subtotal)
			.update();
	}

	private void rol(String rol) {
		jdbc.sql("update public.usuario_negocios set rol = :r where negocio_id = :n")
			.param("r", rol)
			.param("n", resto)
			.update();
	}

	@Test
	void rd2CostosYMargenesPorPlato() {
		UUID mila = plato("Milanesa");
		costo(mila, "3000", "70", mes.minusDays(20));
		costo(mila, "3300", "67", mes.plusDays(5));
		costo(mila, "3600", "64", mes.plusDays(9));
		costo(mila, "9000", "10", mes.plusMonths(1));
		UUID nuevo = plato("Bife");
		costo(nuevo, "5000", "60", mes.plusDays(9));
		costo(nuevo, "4500", "64", mes.plusDays(12));
		costo(plato("Agua"), "100", null, mes.minusDays(1));
		UUID inactivo = plato("Viejo");
		costo(inactivo, "100", "80", mes.minusDays(5));
		costo(inactivo, "900", "10", mes.plusDays(5));
		jdbc.sql("update public.platos set activo = false where id = :i").param("i", inactivo).update();
		costo(plato("Del mes que sigue"), "100", "50", mes.plusMonths(1));
		plato("Sin costo");

		MvcTestResult lista = ver(resto, PLATOS + ANTERIOR);
		assertThat(lista).bodyJson()
			.extractingPath("$.filas[*].nombre")
			.asArray()
			.containsExactly("Milanesa", "Bife", "Agua", "Viejo");
		assertThat(lista).bodyJson().isLenientlyEqualTo("""
				{"desde": "%s", "hasta": "%s", "filas": [
				 {"activo": true, "desde": null, "costoInicial": 3000.00, "costoFinal": 3600.00, "variacionCosto": 20.0,
				  "margenInicial": 70.00, "margenFinal": 64.00, "variacionMargen": -6.0},
				 {"desde": "%s", "costoInicial": 5000.00, "variacionCosto": -10.0, "variacionMargen": 4.0},
				 {"variacionCosto": 0.0, "margenInicial": null, "margenFinal": null, "variacionMargen": null},
				 {"activo": false}]}""".formatted(mes, mes.plusMonths(1).minusDays(1),
				mediodia(mes.plusDays(9)).toInstant()));

		MvcTestResult detalle = ver(resto, PLATOS + "/" + mila + ANTERIOR);
		assertThat(detalle).bodyJson().isLenientlyEqualTo("""
				{"nombre": "Milanesa", "puntos": [{"fecha": "%s", "costo": 3000.00, "margen": 70.00},
				 {"costo": 3300.00, "margen": 67.00}, {"costo": 3600.00, "margen": 64.00}]}"""
			.formatted(mes.atStartOfDay(ZONA).toInstant()));
		assertThat(detalle).bodyJson().extractingPath("$.puntos").asArray().hasSize(3);
	}

	@Test
	void rd2PreciosDeInsumosSinLosAnulados() {
		UUID queso = insumo("Queso", "KG");
		precio(queso, "7000", mes.minusMonths(2), false);
		precio(queso, "8000", mes.minusDays(1), false);
		precio(queso, "9120", mes.plusDays(3), false);
		precio(queso, "20000", mes.plusDays(4), true);
		UUID sal = insumo("Sal", "KG");
		precio(sal, "500", mes.minusDays(3), false);
		insumo("Sin precio", "KG");

		contiene(INSUMOS + ANTERIOR, """
				{"filas": [{"nombre": "Queso", "unidad": "KG", "inicial": 8000.00, "ultimo": 9120.00, "variacion": 14.0},
				 {"nombre": "Sal", "variacion": 0.0}]}""");
		assertThat(ver(resto, INSUMOS + "/" + queso + ANTERIOR)).bodyJson()
			.extractingPath("$.puntos[*].precio")
			.asArray()
			.containsExactly(8000.0, 9120.0);
		contiene(INSUMOS, "{\"filas\": [{\"nombre\": \"Queso\", \"inicial\": 9120.00, \"variacion\": 0.0}, {}]}");
		contiene(INSUMOS + "/" + queso, "{\"nombre\": \"Queso\", \"puntos\": [{\"precio\": 9120.00}]}");
	}

	@Test
	void rd3ComprasPorProveedor() {
		UUID lacteos = proveedor("Lácteos del Sur");
		UUID central = proveedor("Mayorista Central");
		UUID queso = insumo("Queso", "KG");
		UUID leche = insumo("Leche", "L");
		item(factura(lacteos, "1", mes.minusDays(40)), queso, "1", "KG", "1", "1");
		item(factura(lacteos, "9000", mes.minusDays(2)), queso, "1", "KG", "8000", "8000");
		UUID uno = factura(lacteos, "120000", mes);
		item(uno, queso, "2", "KG", "8400", "16800");
		item(uno, leche, "10", "L", "900", "9000");
		UUID dos = factura(lacteos, "80000", mes.plusMonths(1).minusDays(1));
		item(dos, queso, "500", "G", "8.80", "4400");
		item(comprobante(lacteos, "FACTURA", "ANULADO", "5000", mes.plusDays(2)), queso, "9", "KG", "1", "9");
		item(comprobante(lacteos, "FACTURA", "POR_REVISAR", "5000", mes.plusDays(2)), queso, "9", "KG", "1", "9");
		item(comprobante(lacteos, "REMITO", "CONFIRMADO", "0", mes.plusDays(2)), queso, "9", "KG", "1", "9");
		item(factura(central, "500", mes.plusDays(4)), queso, "1", "KG", "99999", "400");
		UUID afuera = factura(central, "300", mes.plusDays(5));
		item(afuera, leche, "1", "L", "300", "300");
		jdbc.sql("update public.comprobante_items set excluido = true where comprobante_id = :c")
			.param("c", afuera)
			.update();

		contiene(COMPRAS + ANTERIOR, """
				{"total": 200800.00, "barras": [{"nombre": "Lácteos del Sur", "monto": 200000.00},
				  {"nombre": "Mayorista Central", "monto": 800.00}],
				 "filas": [{"nombre": "Lácteos del Sur", "facturas": 2, "monto": 200000.00, "insumos": 2, "variacion": 10.0},
				  {"nombre": "Mayorista Central", "facturas": 2, "insumos": 1, "variacion": null}]}""");
		contiene(COMPRAS + "/" + lacteos + ANTERIOR, """
				{"nombre": "Lácteos del Sur", "total": 200000.00, "otrosConceptos": 169800.00, "insumos": [
				 {"nombre": "Queso", "unidad": "KG", "cantidad": 2.5, "monto": 21200.00, "variacion": 10.0},
				 {"nombre": "Leche", "unidad": "L", "cantidad": 10.0, "monto": 9000.00, "variacion": null}]}""");
		contiene(COMPRAS, "{\"total\": 0, \"barras\": [], \"filas\": []}");
	}

	@Test
	void rd3ElTotalDelMesCoincideConElGastoDelMes() {
		UUID lacteos = proveedor("Lácteos del Sur");
		LocalDate hoy = LocalDate.now(ZONA);
		factura(lacteos, "1200.50", hoy);
		factura(proveedor("Otro"), "300", hoy.withDayOfMonth(1));
		contiene(COMPRAS, "{\"total\": 1500.50}");
		assertThat(mvc.get()
			.uri("/comprobantes/gasto")
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())).bodyJson().isLenientlyEqualTo("{\"total\": 1500.50}");
	}

	@Test
	void rd3OchoBarrasYElRestoEnOtros() {
		for (int i = 1; i <= 10; i++) {
			factura(proveedor("Proveedor " + i), String.valueOf(i * 100), mes);
		}
		MvcTestResult compras = ver(resto, COMPRAS + ANTERIOR);
		assertThat(compras).bodyJson().extractingPath("$.filas").asArray().hasSize(10);
		assertThat(compras).bodyJson().extractingPath("$.barras").asArray().hasSize(9);
		assertThat(compras).bodyJson().extractingPath("$.barras[8]").asMap().containsEntry("nombre", "Otros")
			.containsEntry("monto", 300.0);
	}

	@ParameterizedTest
	@ValueSource(strings = { PLATOS, INSUMOS, COMPRAS })
	void rd2SinDatosPeriodoInvalidoRolYPlan(String tipo) {
		contiene(tipo, "{\"filas\": []}");
		contiene(tipo + "?periodo=12-meses", "{\"filas\": []}");
		assertThat(ver(resto, tipo + "?periodo=siempre")).hasStatus(400);
		assertThat(ver(resto, tipo + "/no-es-un-id")).hasStatus(400);
		assertThat(ver(resto, tipo + "/" + UUID.randomUUID())).hasStatus(404);

		String detalle = tipo + "/" + UUID.randomUUID();
		rol("ENCARGADO");
		assertThat(ver(resto, tipo)).hasStatusOk();
		rol("COCINERO");
		assertThat(ver(resto, tipo)).hasStatus(403);
		assertThat(ver(resto, detalle)).hasStatus(403);
		rol("DUENO");
		jdbc.sql("update public.negocios set plan = 'BASICO' where id = :n").param("n", resto).update();
		assertThat(ver(resto, tipo)).hasStatus(403)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(NegocioActivo.PLAN_AVANZADO);
		assertThat(ver(resto, detalle)).hasStatus(403);
	}

	@Test
	void cp12SoloLosDatosDelNegocioActivo() {
		UUID mila = plato("Milanesa");
		costo(mila, "3000", "70", mes);
		UUID queso = insumo("Queso", "KG");
		precio(queso, "8000", mes, false);
		UUID lacteos = proveedor("Lácteos del Sur");
		item(factura(lacteos, "1000", mes), queso, "1", "KG", "1000", "1000");
		UUID otro = negocio();

		for (String tipo : new String[] { PLATOS, INSUMOS, COMPRAS }) {
			assertThat(ver(otro, tipo + ANTERIOR)).bodyJson().extractingPath("$.filas").asArray().isEmpty();
		}
		assertThat(ver(otro, PLATOS + "/" + mila)).hasStatus(404);
		assertThat(ver(otro, INSUMOS + "/" + queso)).hasStatus(404);
		assertThat(ver(otro, COMPRAS + "/" + lacteos)).hasStatus(404);
	}

	@Test
	void rd4ExcelDeCostosYMargenes() {
		UUID mila = plato("Milanesa");
		costo(mila, "5836.80", "59.8", mes.minusDays(20));
		costo(mila, "7296", "49.7", mes.plusDays(5));
		UUID agua = plato("Agua");
		costo(agua, "100", null, mes.plusDays(9));
		LocalDate ultimo = mes.plusMonths(1).minusDays(1);

		Map<String, List<List<Object>>> hojas = excel(resto, PLATOS + ANTERIOR);
		assertThat(hojas).containsOnlyKeys("Resumen", "Detalle");
		assertThat(hojas.get("Resumen")).containsExactly(List.of("Reporte", "Costos y márgenes por plato"),
				List.of("Negocio", "Donato"), List.of("Período", "Del " + dia(mes) + " al " + dia(ultimo)),
				List.of("Moneda", "ARS"),
				List.of("Plato", "Estado", "Con datos desde", "Costo al comienzo", "Costo", "Variación",
						"Margen al comienzo", "Margen", "Diferencia (puntos)"),
				asList("Milanesa", "Activo", null, 5836.8, 7296.0, 0.25, 0.598, 0.497, -10.1),
				asList("Agua", "Activo", mes.plusDays(9).atTime(12, 0), 100.0, 100.0, 0.0));
		assertThat(hojas.get("Detalle")).containsExactly(List.of("Plato", "Desde el", "Costo", "Margen"),
				List.of("Milanesa", mes.atStartOfDay(), 5836.8, 0.598),
				List.of("Milanesa", mes.plusDays(5).atTime(12, 0), 7296.0, 0.497),
				List.of("Agua", mes.plusDays(9).atTime(12, 0), 100.0));

		MvcTestResult r = ver(resto, PLATOS + ANTERIOR + "&formato=xlsx");
		assertThat(r).hasContentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
			.hasHeader("Content-Disposition",
					"attachment; filename=\"costos-margenes_" + mes + "_" + ultimo + ".xlsx\"");
	}

	@Test
	void rd4ExcelDePreciosConNombresQueParecenFormulas() {
		UUID raro = insumo("=1+1", "KG");
		precio(raro, "8000", mes.minusDays(1), false);
		precio(raro, "9000", mes.plusDays(2), false);
		precio(raro, "20000", mes.plusDays(3), true);
		precio(raro, "10000", mes.plusDays(4), false);
		precio(insumo("Sal & <pimienta>", "G"), "0.50", mes.minusDays(1), false);

		Map<String, List<List<Object>>> hojas = excel(resto, INSUMOS + ANTERIOR);
		assertThat(hojas.get("Resumen")).contains(asList("=1+1", "kg", null, 8000.0, 10000.0, 0.25),
				asList("Sal & <pimienta>", "g", null, 0.5, 0.5, 0.0));
		assertThat(hojas.get("Detalle")).containsExactly(List.of("Insumo", "Unidad", "Desde el", "Precio"),
				List.of("=1+1", "kg", mes.atStartOfDay(), 8000.0),
				List.of("=1+1", "kg", mes.plusDays(2).atTime(12, 0), 9000.0),
				List.of("=1+1", "kg", mes.plusDays(4).atTime(12, 0), 10000.0),
				List.of("Sal & <pimienta>", "g", mes.atStartOfDay(), 0.5));
	}

	@Test
	void rd4ExcelDeComprasCierraConElTotal() {
		UUID lacteos = proveedor("Lácteos del Sur");
		UUID queso = insumo("Queso", "KG");
		item(factura(lacteos, "9000", mes.minusDays(2)), queso, "1", "KG", "8000", "8000");
		UUID uno = factura(lacteos, "25000", mes);
		item(uno, queso, "2500", "G", "8.80", "22000");
		factura(proveedor("Solo total"), "500", mes);
		item(factura(proveedor("Sin IVA"), "100", mes), queso, "1", "KG", "100", "100");

		Map<String, List<List<Object>>> hojas = excel(resto, COMPRAS + ANTERIOR);
		assertThat(hojas.get("Resumen")).endsWith(
				List.of("Proveedor", "Monto", "Facturas", "Insumos", "Variación de precios"),
				List.of("Lácteos del Sur", 25000.0, 1.0, 1.0, 0.1), List.of("Solo total", 500.0, 1.0, 0.0),
				List.of("Sin IVA", 100.0, 1.0, 1.0), List.of("Total", 25600.0));
		assertThat(hojas.get("Detalle")).containsExactly(
				List.of("Proveedor", "Insumo", "Cantidad", "Unidad", "Monto", "Variación"),
				List.of("Lácteos del Sur", "Queso", 2.5, "kg", 22000.0, 0.1),
				asList("Lácteos del Sur", "IVA y otros conceptos", null, null, 3000.0),
				asList("Solo total", "IVA y otros conceptos", null, null, 500.0),
				List.of("Sin IVA", "Queso", 1.0, "kg", 100.0));
	}

	@ParameterizedTest
	@ValueSource(strings = { PLATOS, INSUMOS, COMPRAS })
	void rd4SinDatosInvalidosRolPlanYOtroNegocio(String tipo) {
		costo(plato("Milanesa"), "3000", "70", mes);
		UUID queso = insumo("Queso", "KG");
		precio(queso, "8000", mes, false);
		item(factura(proveedor("Lácteos"), "1000", mes), queso, "1", "KG", "1000", "1000");
		assertThat(excel(resto, tipo + ANTERIOR)).hasSize(2);
		Map<String, List<List<Object>>> vacio = excel(negocio(), tipo + ANTERIOR);
		assertThat(vacio).containsOnlyKeys("Resumen");
		assertThat(vacio.get("Resumen")).hasSize(5).endsWith(List.of("No hay datos en este período."));

		String descarga = tipo + "?formato=xlsx";
		assertThat(ver(resto, tipo + "?formato=pdf")).hasStatus(400);
		assertThat(ver(resto, descarga + "&periodo=siempre")).hasStatus(400);
		rol("ENCARGADO");
		assertThat(ver(resto, descarga)).hasStatusOk();
		rol("COCINERO");
		assertThat(ver(resto, descarga)).hasStatus(403);
		rol("DUENO");
		jdbc.sql("update public.negocios set plan = 'BASICO' where id = :n").param("n", resto).update();
		assertThat(ver(resto, descarga)).hasStatus(403);
	}

	@Test
	void rnf01UnAnoDeDatosEnMenosDe2Segundos() {
		jdbc.sql("""
				with i as (insert into public.ingredientes (negocio_id, nombre, unidad_medida)
				    select :n, 'Insumo ' || k, 'KG' from generate_series(1, 200) k returning id),
				h as (insert into public.historial_precios (ingrediente_id, precio_unitario, origen, usuario_id, fecha_registro)
				    select id, 1000 + s, 'AJUSTE_MANUAL', :u, now() - make_interval(days => s) from i, generate_series(0, 364) s),
				p as (insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, margen_objetivo_pct)
				    select :n, 'Plato ' || k, 'PRINCIPALES', 1, 65 from generate_series(1, 200) k returning id),
				c as (insert into public.historial_costos_plato (plato_id, costo_porcion, margen_real_pct, fecha_registro)
				    select id, 1000 + s, 50, now() - make_interval(days => s) from p, generate_series(0, 364) s),
				v as (insert into public.proveedores (negocio_id, razon_social, cuit)
				    select :n, 'Proveedor ' || k, '30-' || (20000000 + k) || '-1' from generate_series(1, 20) k returning id),
				f as (insert into public.comprobantes (negocio_id, proveedor_id, tipo, estado, origen, numero_comprobante,
				    monto_total, fecha_emision, confirmado_por, confirmado_at)
				    select :n, id, 'FACTURA', 'CONFIRMADO', 'MANUAL', 'F' || s, 20000, current_date - s * 7, :u, now()
				    from v, generate_series(0, 51) s returning id)
				insert into public.comprobante_items (comprobante_id, ingrediente_id, descripcion, cantidad, unidad,
				    precio_unitario, subtotal)
				select f.id, t.id, 'Ítem', 1, 'KG', 1000, 1000 from f, (select id from i limit 15) t""")
			.param("n", resto)
			.param("u", ana)
			.update();

		for (String tipo : new String[] { PLATOS, INSUMOS, COMPRAS }) {
			long inicio = System.nanoTime();
			MvcTestResult respuesta = ver(resto, tipo + "?periodo=12-meses");
			Duration tardo = Duration.ofNanos(System.nanoTime() - inicio);
			System.out.println("RNF-01 " + tipo + ": " + tardo.toMillis() + " ms");
			assertThat(respuesta).hasStatusOk().bodyJson().extractingPath("$.filas").asArray().isNotEmpty();
			assertThat(tardo).isLessThan(Duration.ofSeconds(2));

			// La primera descarga incluye el arranque en frío de Java: se informa, y el límite se le pide a la segunda.
			for (String vez : List.of("primera", "segunda")) {
				inicio = System.nanoTime();
				respuesta = ver(resto, tipo + "?periodo=12-meses&formato=xlsx");
				tardo = Duration.ofNanos(System.nanoTime() - inicio);
				System.out.println("RNF-01 " + tipo + " en Excel, " + vez + ": " + tardo.toMillis() + " ms, "
						+ respuesta.getResponse().getContentAsByteArray().length / 1024 + " KB");
			}
			assertThat(respuesta).hasStatusOk();
			assertThat(tardo).isLessThan(Duration.ofSeconds(2));
		}
	}

}
