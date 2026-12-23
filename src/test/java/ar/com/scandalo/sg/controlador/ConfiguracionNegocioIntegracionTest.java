package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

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
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.NoDisponible;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.servicio.LectorOcr;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;
import ar.com.scandalo.sg.servicio.ServicioConfiguracionNegocio;

/** Datos, plan, descarga y eliminación del negocio (SG-2, SG-7, SG-8, CP-11.3, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ConfiguracionNegocioIntegracionTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private JdbcClient jdbc;

	@MockitoBean
	private AlmacenArchivos almacen;

	@MockitoBean
	private LectorOcr lector;

	private UUID donato;

	private UUID resto;

	@BeforeEach
	void preparar() {
		donato = usuario("Donato");
		resto = negocio("Donato Resto");
	}

	private UUID usuario(String nombre) {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, id + "@ejemplo.com", nombre, Instant.now());
		return id;
	}

	private UUID negocio(String nombre) {
		return negocios.crearConDueno(donato, new NuevoNegocio(nombre, Rubro.BAR, null, Moneda.ARS, Plan.AVANZADO));
	}

	private UUID sumar(String rol) {
		UUID id = usuario("Laura");
		jdbc.sql("insert into public.usuario_negocios (usuario_id, negocio_id, rol) values (:u, :n, :r)")
			.param("u", id)
			.param("n", resto)
			.param("r", rol)
			.update();
		return id;
	}

	private UUID invitacion() {
		return jdbc.sql("""
				insert into public.invitaciones (negocio_id, email, rol, token, invitado_por)
				values (:n, 'pablo@ejemplo.com', 'COCINERO', :t, :u) returning id""")
			.param("n", resto)
			.param("t", UUID.randomUUID().toString())
			.param("u", donato)
			.query(UUID.class)
			.single();
	}

	private MvcTestResult pedir(UUID quien, HttpMethod metodo, String ruta, String cuerpo) {
		return pedirEn(quien, resto, resto, metodo, ruta, cuerpo);
	}

	private MvcTestResult pedirEn(UUID quien, UUID activo, UUID id, HttpMethod metodo, String ruta, String cuerpo) {
		return mvc.method(metodo)
			.uri("/negocios/" + id + ruta)
			.header(NegocioActivo.CABECERA, activo)
			.with(jwt().jwt(j -> j.subject(quien.toString()).claim("email", quien + "@ejemplo.com")))
			.contentType(MediaType.APPLICATION_JSON)
			.content(cuerpo)
			.exchange();
	}

	private static String datos(String nombre, String cuit, String moneda) {
		return "{\"nombre\": \"%s\", \"rubro\": \"CAFETERIA\", \"cuit\": \"%s\", \"moneda\": \"%s\"}".formatted(nombre, cuit,
				moneda);
	}

	private MvcTestResult aBasico(UUID... avisados) {
		return pedir(donato, HttpMethod.PUT, "/plan", "{\"plan\": \"BASICO\", \"quitar\": [%s]}"
			.formatted(String.join(",", Stream.of(avisados).map(u -> "\"" + u + "\"").toList())));
	}

	private MvcTestResult eliminar(String nombre) {
		return pedir(donato, HttpMethod.DELETE, "", "{\"nombre\": \"" + nombre + "\"}");
	}

	private String delNegocio(String columna) {
		return jdbc.sql("select " + columna + "::text from public.negocios where id = :n")
			.param("n", resto)
			.query(String.class)
			.optional()
			.orElse(null);
	}

	private long miembros() {
		return jdbc.sql("select count(*) from public.usuario_negocios where negocio_id = :n")
			.param("n", resto)
			.query(Long.class)
			.single();
	}

	@Test
	void cambiaLosDatosSinTocarElPlan() {
		assertThat(pedir(donato, HttpMethod.PUT, "", datos(" Donato Centro ", "30-71234567-1", "USD"))).hasStatus(204);
		assertThat(delNegocio("nombre || '|' || tipo_rubro || '|' || cuit_rut || '|' || moneda_defecto || '|' || plan"))
			.isEqualTo("Donato Centro|CAFETERIA|30-71234567-1|USD|AVANZADO");
	}

	@ParameterizedTest
	@CsvSource(nullValues = "-", value = { "Bar,30-71234567-9,ARS,El CUIT no es válido. Revisá los 11 números.",
			"'  ',,ARS,Escribí el nombre del negocio.", "Bar,,,-", "Bar,,EUR,-" })
	void rechazaDatosInvalidos(String nombre, String cuit, String moneda, String mensaje) {
		MvcTestResult r = pedir(donato, HttpMethod.PUT, "",
				datos(nombre, cuit == null ? "" : cuit, moneda == null ? "" : moneda));
		assertThat(r).hasStatus(400);
		if (mensaje != null) {
			assertThat(r).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
		}
		assertThat(delNegocio("nombre")).isEqualTo("Donato Resto");
	}

	@ParameterizedTest
	@CsvSource({ "PUT,''", "PUT,/plan", "GET,/descarga", "DELETE,''" })
	void soloElDuenoYSoloEnSuNegocio(String metodo, String ruta) {
		String cuerpo = switch (metodo + ruta) {
			case "PUT" -> datos("Otro", "", "ARS");
			case "PUT/plan" -> "{\"plan\": \"BASICO\"}";
			default -> "{\"nombre\": \"Donato Resto\"}";
		};
		UUID encargada = sumar("ENCARGADO");
		assertThat(pedir(encargada, HttpMethod.valueOf(metodo), ruta, cuerpo)).hasStatus(403);
		// CP-12: con otro negocio activo, este no existe.
		UUID bar = negocio("Donato Bar");
		assertThat(pedirEn(donato, bar, resto, HttpMethod.valueOf(metodo), ruta, cuerpo)).hasStatus(404);
		assertThat(delNegocio("nombre || plan")).isEqualTo("Donato RestoAVANZADO");
	}

	@Test
	void alPasarAlBasicoQuedaSoloQuienLoPide() {
		UUID laura = sumar("ENCARGADO");
		UUID invitacion = invitacion();
		assertThat(aBasico(laura, invitacion)).hasStatus(204);
		assertThat(delNegocio("plan")).isEqualTo("BASICO");
		assertThat(miembros()).isEqualTo(1);
		assertThat(jdbc.sql("select estado from public.invitaciones where id = :i").param("i", invitacion).query().singleValue())
			.isEqualTo("CANCELADA");
		// CP-11.3
		assertThat(pedir(donato, HttpMethod.GET, "/usuarios", "")).hasStatus(403)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(NegocioActivo.PLAN_AVANZADO);
		assertThat(pedir(laura, HttpMethod.GET, "/usuarios", "")).hasStatus(403)
			.bodyJson()
			.extractingPath("$.detalles[0]")
			.isEqualTo("sin_acceso");

		assertThat(pedir(donato, HttpMethod.PUT, "/plan", "{\"plan\": \"AVANZADO\"}")).hasStatus(204);
		assertThat(pedir(donato, HttpMethod.GET, "/usuarios", "")).hasStatusOk();
	}

	@Test
	void siCambioElEquipoVuelveAPreguntar() {
		UUID laura = sumar("ENCARGADO");
		assertThat(aBasico()).hasStatus(409)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(ServicioConfiguracionNegocio.CAMBIO_EL_EQUIPO);
		assertThat(aBasico(laura, UUID.randomUUID())).hasStatus(409);
		assertThat(delNegocio("plan")).isEqualTo("AVANZADO");
		assertThat(miembros()).isEqualTo(2);
	}

	@Test
	void repetirElPlanNoHaceNada() {
		UUID laura = sumar("COCINERO");
		assertThat(aBasico(laura)).hasStatus(204);
		assertThat(aBasico()).hasStatus(204);
		assertThat(pedir(donato, HttpMethod.PUT, "/plan", "{}")).hasStatus(400);
	}

	@Test
	void dosDuenosQueBajanElPlanALaVezNoDejanElNegocioSinNadie() {
		UUID socia = sumar("DUENO");
		CompletableFuture<Integer> uno = estado(() -> aBasico(socia));
		CompletableFuture<Integer> otro = estado(() -> pedir(socia, HttpMethod.PUT, "/plan",
				"{\"plan\": \"BASICO\", \"quitar\": [\"" + donato + "\"]}"));
		assertThat(List.of(uno.join(), otro.join())).containsExactlyInAnyOrder(204, 403);
		assertThat(miembros()).isEqualTo(1);
	}

	private static CompletableFuture<Integer> estado(Supplier<MvcTestResult> pedido) {
		return CompletableFuture.supplyAsync(() -> pedido.get().getResponse().getStatus());
	}

	@Test
	void descargaSoloLoDeEseNegocio() throws IOException {
		llenar(resto, "=1+1");
		llenar(negocio("Donato Bar"), "Ajeno");
		MvcTestResult r = pedir(donato, HttpMethod.GET, "/descarga", "");
		assertThat(r).hasStatusOk().hasHeader("Content-Type", "application/zip").hasHeader("Cache-Control", "no-store");
		Map<String, String> planillas = descomprimir(r.getResponse().getContentAsByteArray());
		assertThat(planillas).containsOnlyKeys("insumos.csv", "precios.csv", "proveedores.csv", "platos.csv",
				"recetas.csv", "comprobantes.csv", "renglones.csv", "pedidos.csv");
		assertThat(planillas.values()).allSatisfy(p -> assertThat(p).startsWith("\uFEFF").doesNotContain("Ajeno"));
		assertThat(planillas.get("insumos.csv")).contains("\r\n'=1+1;Lácteos;kg;1850,50;0,000;;\r\n");
		assertThat(planillas.get("precios.csv")).contains("'=1+1;").contains(";1850,50;Ajuste manual;;No\r\n");
		assertThat(planillas.get("proveedores.csv")).contains("Distribuidora;30-71234567-1;").endsWith(";Sí;'=1+1\r\n");
		assertThat(planillas.get("platos.csv")).contains("Milanesa;Principales;Sí;2;50,00;70,00;170,00;200,00\r\n");
		assertThat(planillas.get("recetas.csv")).contains("Milanesa;'=1+1;0,500;kg;10,00;100,00\r\n");
		assertThat(planillas.get("comprobantes.csv"))
			.contains("Factura;A-1;Distribuidora;23/12/2026;1850,50;Confirmado;");
		assertThat(planillas.get("renglones.csv")).contains("A-1;Distribuidora;Queso;'=1+1;1,000;kg;1850,50;1850,50;No\r\n");
		assertThat(planillas.get("pedidos.csv")).contains("\r\nDistribuidora;Borrador;").contains(";;;;'=1+1;1,000;;kg;\r\n");
	}

	private static Map<String, String> descomprimir(byte[] zip) throws IOException {
		Map<String, String> archivos = new HashMap<>();
		try (ZipInputStream entrada = new ZipInputStream(new ByteArrayInputStream(zip))) {
			for (ZipEntry e = entrada.getNextEntry(); e != null; e = entrada.getNextEntry()) {
				archivos.put(e.getName(), new String(entrada.readAllBytes(), StandardCharsets.UTF_8));
			}
		}
		return archivos;
	}

	/** Las tablas salen del catálogo: si se suma una y no se borra o no se prueba, esto falla. */
	@Test
	void eliminaTodoLoDelNegocioYNadaDeLosDemas() {
		UUID bar = negocio("Donato Bar");
		llenar(bar, "Ajeno");
		Map<String, Long> antes = filas();
		UUID delivery = negocio("Donato Delivery");
		llenar(delivery, "Queso");
		assertThat(filas()).allSatisfy((tabla, n) -> assertThat(n).as(tabla).isGreaterThan(antes.get(tabla)));

		assertThat(pedirEn(donato, delivery, delivery, HttpMethod.DELETE, "", "{\"nombre\": \"Donato Delivery\"}"))
			.hasStatus(204);

		assertThat(filas()).isEqualTo(antes);
		verify(almacen).borrar(eq(Bucket.COMPROBANTES),
				argThat(r -> r.size() == 2 && r.stream().allMatch(x -> x.startsWith(delivery + "/"))));
		verify(almacen).borrar(Bucket.PLATOS, List.of(delivery + "/foto.jpg"));
		assertThat(pedirEn(donato, bar, bar, HttpMethod.GET, "/usuarios", "")).hasStatusOk();
		assertThat(pedirEn(donato, delivery, delivery, HttpMethod.GET, "/usuarios", "")).hasStatus(403);
	}

	private Map<String, Long> filas() {
		List<String> tablas = jdbc.sql("""
				with recursive dependen as (
				    select 'public.negocios'::regclass::oid as tabla
				    union
				    select c.conrelid from pg_constraint c join dependen d on c.confrelid = d.tabla where c.contype = 'f')
				select tabla::regclass::text from dependen""").query(String.class).list();
		assertThat(tablas).hasSizeGreaterThanOrEqualTo(17);
		Map<String, Long> filas = new TreeMap<>();
		tablas.forEach(t -> filas.put(t, jdbc.sql("select count(*) from " + t).query(Long.class).single()));
		return filas;
	}

	@Test
	void exigeElNombreExacto() {
		assertThat(eliminar("Donato resto")).hasStatus(400)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(ServicioConfiguracionNegocio.NOMBRE_NO_COINCIDE);
		assertThat(eliminar("")).hasStatus(400);
		assertThat(delNegocio("nombre")).isNotNull();
		verifyNoInteractions(almacen);
	}

	@Test
	void siStorageFallaElNegocioSigue() {
		llenar(resto, "Queso");
		doThrow(new NoDisponible("caído", null)).when(almacen).borrar(eq(Bucket.PLATOS), anyList());
		Map<String, Long> antes = filas();
		assertThat(eliminar("Donato Resto")).hasStatus(503)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(ServicioConfiguracionNegocio.NO_SE_ELIMINO);
		assertThat(filas()).isEqualTo(antes);
	}

	@Test
	void borraLosArchivosEnTandas() {
		jdbc.sql("""
				insert into public.tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo)
				select :n, :u, 'MENU', :n || '/' || g from generate_series(1, 1001) g""")
			.param("n", resto)
			.param("u", donato)
			.update();
		assertThat(eliminar("Donato Resto")).hasStatus(204);
		verify(almacen, times(2)).borrar(eq(Bucket.COMPROBANTES), anyList());
	}

	/** La carga espera a que termine la eliminación, falla y borra lo que había subido. */
	@Test
	void unaCargaEnCursoNoDejaArchivosNiFilas() throws Exception {
		llenar(resto, "Queso");
		CountDownLatch subido = new CountDownLatch(1);
		CountDownLatch borrando = new CountDownLatch(1);
		doAnswer(i -> {
			subido.countDown();
			return borrando.await(10, TimeUnit.SECONDS);
		}).when(almacen).guardar(any(), any(), any(), any());
		doAnswer(i -> {
			borrando.countDown();
			Thread.sleep(300);
			return null;
		}).when(almacen).borrar(eq(Bucket.PLATOS), anyList());

		CompletableFuture<Integer> carga = estado(() -> mvc.post()
			.uri("/comprobantes")
			.multipart()
			.file(new MockMultipartFile("archivos", "f.pdf", "application/pdf",
					"%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII)))
			.param("tipo", "FACTURA")
			.header(NegocioActivo.CABECERA, resto)
			.with(jwt().jwt(j -> j.subject(donato.toString()).claim("email", donato + "@ejemplo.com")))
			.exchange());
		assertThat(subido.await(10, TimeUnit.SECONDS)).isTrue();
		assertThat(eliminar("Donato Resto")).hasStatus(204);

		assertThat(carga.join()).isGreaterThanOrEqualTo(400);
		assertThat(delNegocio("nombre")).isNull();
		verify(almacen, times(2)).borrar(eq(Bucket.COMPROBANTES), anyList());
	}

	/** Una fila en cada tabla que depende del negocio. */
	private void llenar(UUID n, String insumo) {
		UUID ingrediente = crear("""
				insert into public.ingredientes (negocio_id, nombre, categoria, unidad_medida, costo_unitario_actual)
				values (:n, '%s', 'LACTEOS', 'KG', 1850.50)""".formatted(insumo), n);
		UUID proveedor = crear("""
				insert into public.proveedores (negocio_id, razon_social, cuit)
				values (:n, 'Distribuidora', '30-71234567-1')""", n);
		UUID plato = crear("""
				insert into public.platos (negocio_id, nombre, categoria, rendimiento_porciones, costo_base_calculado,
				    margen_objetivo_pct, precio_venta_sugerido, precio_carta, ruta_foto)
				values (:n, 'Milanesa', 'PRINCIPALES', 2, 100, 70, 170, 200, :n || '/foto.jpg')""", n);
		UUID tarea = crear("""
				insert into public.tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo)
				values (:n, '%s', 'COMPROBANTE', :n || '/factura.pdf')""".formatted(donato), n);
		crear("""
				insert into public.tareas_ocr (negocio_id, usuario_id, tipo_documento, ruta_archivo)
				values (:n, '%s', 'MENU', :n || '/carta.pdf')""".formatted(donato), n);
		UUID pedido = crear("insert into public.pedidos_proveedor (negocio_id, proveedor_id, creado_por) values (:n, '%s', '%s')"
			.formatted(proveedor, donato), n);
		UUID comprobante = crear("""
				insert into public.comprobantes (negocio_id, proveedor_id, tarea_ocr_id, pedido_id, tipo, numero_comprobante,
				    fecha_emision, monto_total, estado, origen, ruta_archivo)
				values (:n, '%s', '%s', '%s', 'FACTURA', 'A-1', '2026-12-23', 1850.50, 'CONFIRMADO', 'OCR',
				    :n || '/factura.pdf')""".formatted(proveedor, tarea, pedido), n);
		crear("""
				insert into public.comprobante_items (comprobante_id, ingrediente_id, descripcion, cantidad, unidad,
				    precio_unitario, subtotal)
				select '%s', '%s', 'Queso', 1, 'KG', 1850.50, 1850.50 where :n is not null"""
			.formatted(comprobante, ingrediente), n);
		crear("insert into public.proveedores_ingredientes (proveedor_id, ingrediente_id) select '%s', '%s' where :n is not null"
			.formatted(proveedor, ingrediente), n);
		crear("""
				insert into public.historial_precios (ingrediente_id, precio_unitario, origen)
				select '%s', 1850.50, 'AJUSTE_MANUAL' where :n is not null""".formatted(ingrediente), n);
		crear("""
				insert into public.plato_items (plato_id, ingrediente_id, cantidad_bruta, unidad, porcentaje_merma,
				    costo_calculado_item)
				select '%s', '%s', 0.5, 'KG', 10, 100 where :n is not null""".formatted(plato, ingrediente), n);
		crear("insert into public.historial_costos_plato (plato_id, costo_porcion) select '%s', 50 where :n is not null"
			.formatted(plato), n);
		crear("""
				insert into public.pedido_items (pedido_id, ingrediente_id, cantidad_solicitada)
				select '%s', '%s', 1 where :n is not null""".formatted(pedido, ingrediente), n);
		UUID venta = crear("insert into public.ventas (negocio_id, plato_id, cantidad, usuario_id) values (:n, '%s', 1, '%s')"
			.formatted(plato, donato), n);
		crear("""
				insert into public.movimientos_stock (negocio_id, ingrediente_id, venta_id, tipo_movimiento, cantidad,
				    stock_resultante) values (:n, '%s', '%s', 'SALIDA_VENTA', -1, 0)""".formatted(ingrediente, venta), n);
		crear("""
				insert into public.alertas (negocio_id, tipo_alerta, nivel_severidad, titulo, mensaje, entidad_tipo, entidad_id)
				values (:n, 'AUMENTO_PRECIO', 'INFO', 't', 'm', 'INGREDIENTE', '%s')""".formatted(ingrediente), n);
		crear("""
				insert into public.invitaciones (negocio_id, email, rol, token, invitado_por)
				values (:n, 'x@ejemplo.com', 'COCINERO', '%s', '%s')""".formatted(UUID.randomUUID(), donato), n);
	}

	private UUID crear(String insert, UUID negocio) {
		return jdbc.sql(insert + " returning id").param("n", negocio).query(UUID.class).single();
	}

}
