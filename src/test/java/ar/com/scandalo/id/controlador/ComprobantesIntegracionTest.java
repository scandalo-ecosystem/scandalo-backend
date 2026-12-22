package ar.com.scandalo.id.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.archivos.AlmacenArchivos;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.Bucket;
import ar.com.scandalo.comun.archivos.AlmacenArchivos.NoDisponible;
import ar.com.scandalo.comun.archivos.TipoArchivo;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.id.servicio.LectorOcr;
import ar.com.scandalo.id.servicio.ServicioComprobantes;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Carga y lista de comprobantes, con PostgreSQL y Storage simulado (CU-08, ID-1, ID-5, CP-03, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ComprobantesIntegracionTest {

	private static final int DIEZ_MB = 10 * 1024 * 1024;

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

	private UUID ana;

	private UUID resto;

	@BeforeEach
	void preparar() {
		ana = UUID.randomUUID();
		usuarios.insertar(ana, ana + "@ejemplo.com", "Ana", Instant.now());
		resto = negocio();
	}

	private UUID negocio() {
		return negocios.crearConDueno(ana, new NuevoNegocio("Donato", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
	}

	private static MockMultipartFile archivo(String nombre, String inicio, int tamano) {
		byte[] datos = Arrays.copyOf(inicio.getBytes(StandardCharsets.ISO_8859_1), tamano);
		return new MockMultipartFile("archivos", nombre, "application/octet-stream", datos);
	}

	private static MockMultipartFile jpg(int tamano) {
		return archivo("foto.jpg", "\u00FF\u00D8\u00FF\u00E0", tamano);
	}

	private static MockMultipartFile[] fotos(int cuantas) {
		return IntStream.range(0, cuantas).mapToObj(i -> jpg(100)).toArray(MockMultipartFile[]::new);
	}

	private MvcTestResult cargar(String tipo, UUID proveedor, MockMultipartFile... archivos) {
		var pedido = mvc.post().uri("/comprobantes").multipart();
		for (MockMultipartFile a : archivos) {
			pedido = pedido.file(a);
		}
		if (proveedor != null) {
			pedido = pedido.param("proveedorId", proveedor.toString());
		}
		return pedido.param("tipo", tipo)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	private MvcTestResult ver(String uri) {
		return mvc.get()
			.uri("/comprobantes" + uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	private int cuantos(String tabla) {
		return jdbc.sql("select count(*) from public." + tabla + " where negocio_id = :n")
			.param("n", resto)
			.query(Integer.class)
			.single();
	}

	private void nadaGuardado() {
		assertThat(cuantos("tareas_ocr")).isZero();
		assertThat(cuantos("comprobantes")).isZero();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	private UUID proveedor(UUID negocio, String razon, boolean activo) {
		return jdbc.sql("""
				insert into public.proveedores (negocio_id, razon_social, cuit, rubro, activo)
				values (:n, :r, '30-71234567-1', 'Almacén', :a) returning id""")
			.param("n", negocio)
			.param("r", razon)
			.param("a", activo)
			.query(UUID.class)
			.single();
	}

	private UUID comprobante(UUID negocio, UUID proveedor, String numero, String estado, String ruta,
			int haceMinutos) {
		return jdbc.sql("""
				insert into public.comprobantes (negocio_id, proveedor_id, tipo, numero_comprobante, fecha_emision,
				    monto_total, estado, origen, ruta_archivo, created_at)
				values (:n, :p, 'FACTURA', :num, '2026-12-10', 32150, :e, :o, :r, now() - make_interval(mins => :m))
				returning id""")
			.param("n", negocio)
			.param("p", proveedor)
			.param("num", numero)
			.param("e", estado)
			.param("o", ruta == null ? "MANUAL" : "OCR")
			.param("r", ruta)
			.param("m", haceMinutos)
			.query(UUID.class)
			.single();
	}

	@Test
	void cp031UnaFotoDe10MbQuedaEnProceso() {
		assertThat(cargar("FACTURA", null, jpg(DIEZ_MB))).hasStatus(202);

		var tarea = jdbc.sql("select * from public.tareas_ocr where negocio_id = :n").param("n", resto).query()
			.singleRow();
		assertThat(tarea).containsEntry("estado", "PENDIENTE")
			.containsEntry("tipo_documento", "COMPROBANTE")
			.containsEntry("usuario_id", ana)
			.containsEntry("intentos", 0);
		var c = jdbc.sql("select * from public.comprobantes where negocio_id = :n").param("n", resto).query()
			.singleRow();
		assertThat(c).containsEntry("tarea_ocr_id", tarea.get("id"))
			.containsEntry("ruta_archivo", tarea.get("ruta_archivo"))
			.containsEntry("proveedor_id", null);
		assertThat((String) tarea.get("ruta_archivo")).matches(resto + "/[0-9a-f-]{36}\\.jpg");
		verify(almacen).guardar(eq(Bucket.COMPROBANTES), eq((String) tarea.get("ruta_archivo")), any(), eq(TipoArchivo.JPG));

		assertThat(ver("")).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				{"encontrados": 1, "comprobantes": [{"tipo": "FACTURA", "numero": null, "proveedor": null,
				 "fecha": null, "total": null, "estado": "EN_PROCESO", "origen": "IMAGEN"}]}""");
	}

	@Test
	void cp032MasDe10MbNoEntra() {
		esError(cargar("FACTURA", null, archivo("grande.pdf", "%PDF-1.7", DIEZ_MB + 1)), 400,
				"El archivo debe ser JPG, PNG o PDF de hasta 10 MB.");
		nadaGuardado();
		verify(almacen, never()).guardar(any(), anyString(), any(), any());
	}

	@Test
	void cp033UnDocxNoEntraAunqueDigaPdf() {
		MvcTestResult r = cargar("FACTURA", null, jpg(100), archivo("remito.pdf", "PK\u0003\u0004", 100));
		esError(r, 400, "El archivo debe ser JPG, PNG o PDF de hasta 10 MB.");
		assertThat(r).bodyJson().extractingPath("$.detalles").asArray().containsExactly("remito.pdf");
		nadaGuardado();
		verify(almacen, never()).guardar(any(), anyString(), any(), any());
	}

	@Test
	void cp034DiezArchivosDiezTareas() {
		assertThat(cargar("REMITO", null, fotos(10))).hasStatus(202);
		assertThat(cuantos("tareas_ocr")).isEqualTo(10);
		assertThat(cuantos("comprobantes")).isEqualTo(10);
		verify(lector).despertar();
	}

	@Test
	void cp035OnceArchivosNoEntran() {
		esError(cargar("FACTURA", null, fotos(11)), 400, "Podés subir hasta 10 archivos por vez.");
		nadaGuardado();
	}

	@Test
	void id1DatosInvalidos() {
		assertThat(cargar("MENU", null, jpg(100))).hasStatus(400);
		assertThat(cargar("FACTURA", null)).hasStatus(400);
		assertThat(ver("?estado=OTRO")).hasStatus(400);
		assertThat(ver("?pagina=0")).hasStatus(400);
	}

	@Test
	void id1ProveedorElegido() {
		UUID central = proveedor(resto, "Mayorista Central", true);
		assertThat(cargar("REMITO", central, archivo("r.pdf", "%PDF-1.4", 50))).hasStatus(202);
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"comprobantes": [{"tipo": "REMITO", "proveedor": "Mayorista Central", "cuit": "30-71234567-1",
				 "rubro": "Almacén", "origen": "PDF"}]}""");
	}

	@Test
	void id1ProveedorAjenoOInactivoEs404YNoGuardaNada() {
		assertThat(cargar("FACTURA", proveedor(negocio(), "Ajeno", true), jpg(100))).hasStatus(404);
		assertThat(cargar("FACTURA", proveedor(resto, "Viejo", false), jpg(100))).hasStatus(404);
		nadaGuardado();
		verify(almacen, never()).guardar(any(), anyString(), any(), any());
	}

	@Test
	void id1SiFallaElAlmacenamientoNoQuedaNada() {
		doNothing().doThrow(new NoDisponible("caído", null)).when(almacen).guardar(any(), anyString(), any(), any());
		esError(cargar("FACTURA", null, fotos(3)), 503, ServicioComprobantes.NO_SE_SUBIO);
		nadaGuardado();
		@SuppressWarnings("unchecked")
		ArgumentCaptor<List<String>> rutas = ArgumentCaptor.forClass(List.class);
		verify(almacen).borrar(eq(Bucket.COMPROBANTES), rutas.capture());
		assertThat(rutas.getValue()).hasSize(2);
		verify(lector, never()).despertar();
	}

	@Test
	void id1SiTampocoSePuedeBorrarAvisaIgual() {
		doThrow(new NoDisponible("caído", null)).when(almacen).guardar(any(), anyString(), any(), any());
		doThrow(new NoDisponible("caído", null)).when(almacen).borrar(any(), anyList());
		esError(cargar("FACTURA", null, jpg(100)), 503, ServicioComprobantes.NO_SE_SUBIO);
	}

	@Test
	void id5PestanasBuscadorYOrden() {
		UUID central = proveedor(resto, "Almacén Central", true);
		comprobante(resto, central, "MM-002154", "POR_REVISAR", "x/a.jpg", 10);
		comprobante(resto, central, "B-00004118", "CONFIRMADO", null, 5);
		comprobante(resto, null, null, "EN_PROCESO", "x/b.pdf", 1);
		comprobante(negocio(), null, "AJENO", "POR_REVISAR", null, 0);

		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"encontrados": 3, "comprobantes": [{"numero": null, "origen": "PDF"},
				 {"numero": "B-00004118", "origen": "MANUAL"},
				 {"numero": "MM-002154", "fecha": "2026-12-10", "total": 32150.00, "origen": "IMAGEN"}]}""");
		assertThat(ver("?estado=POR_REVISAR")).bodyJson().isLenientlyEqualTo("""
				{"encontrados": 1, "comprobantes": [{"numero": "MM-002154"}]}""");
		assertThat(ver("?buscar=mm-0021")).bodyJson().extractingPath("$.encontrados").isEqualTo(1);
		assertThat(ver("?buscar=ALMACEN")).bodyJson().extractingPath("$.encontrados").isEqualTo(2);
		assertThat(ver("?buscar=ajeno")).bodyJson().extractingPath("$.encontrados").isEqualTo(0);
	}


	@Test
	void id5Paginas() {
		assertThat(cargar("FACTURA", null, fotos(10))).hasStatus(202);
		assertThat(ver("")).bodyJson().extractingPath("$.comprobantes").asArray().hasSize(8);
		assertThat(ver("?pagina=2")).bodyJson().extractingPath("$.comprobantes").asArray().hasSize(2);
	}

	@Test
	void id5VerOriginal() {
		UUID propio = comprobante(resto, null, null, "EN_PROCESO", "x/a.jpg", 0);
		when(almacen.enlace(Bucket.COMPROBANTES, "x/a.jpg")).thenReturn("https://storage/firmado");
		assertThat(ver("/" + propio + "/archivo")).hasStatusOk().bodyJson().extractingPath("$.url")
			.isEqualTo("https://storage/firmado");

		when(almacen.enlace(Bucket.COMPROBANTES, "x/a.jpg")).thenThrow(new NoDisponible("caído", null));
		esError(ver("/" + propio + "/archivo"), 503, ServicioComprobantes.NO_SE_ABRIO);
		assertThat(ver("/" + comprobante(resto, null, null, "POR_REVISAR", null, 0) + "/archivo")).hasStatus(404);
	}

	@Test
	void cp121ElArchivoDeOtroNegocioNoExiste() {
		UUID ajeno = comprobante(negocio(), null, null, "EN_PROCESO", "x/ajeno.jpg", 0);
		assertThat(ver("/" + ajeno + "/archivo")).hasStatus(404);
		verify(almacen, never()).enlace(any(), anyString());
	}

	private MvcTestResult descartar(UUID id) {
		return mvc.delete()
			.uri("/comprobantes/" + id)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString())
			.exchange();
	}

	/** Un comprobante cargado, como lo deja el servicio OCR. */
	private UUID leido(String estado, String error) {
		assertThat(cargar("FACTURA", null, jpg(100))).hasStatus(202);
		UUID id = jdbc.sql("""
				update public.comprobantes set estado = :e where negocio_id = :n and estado = 'EN_PROCESO'
				returning id""")
			.param("e", estado)
			.param("n", resto)
			.query(UUID.class)
			.single();
		jdbc.sql("""
				update public.tareas_ocr set error = :err
				where id = (select tarea_ocr_id from public.comprobantes where id = :id)""")
			.param("err", error)
			.param("id", id)
			.update();
		jdbc.sql("insert into public.comprobante_items (comprobante_id, descripcion) values (:id, 'Harina')")
			.param("id", id)
			.update();
		return id;
	}

	@Test
	void cp043LaListaDicePorQueNoSePudo() {
		leido("CON_ERROR", "No parece una factura ni un remito");
		assertThat(ver("")).bodyJson().isLenientlyEqualTo("""
				{"comprobantes": [{"estado": "CON_ERROR", "motivo": "No parece una factura ni un remito"}]}""");
	}

	@Test
	void id21DescartarBorraTodo() {
		for (String estado : List.of("CON_ERROR", "POR_REVISAR")) {
			UUID id = leido(estado, null);
			String ruta = jdbc.sql("select ruta_archivo from public.comprobantes where id = :id")
				.param("id", id)
				.query(String.class)
				.single();
			assertThat(descartar(id)).hasStatus(204);
			nadaGuardado();
			verify(almacen).borrar(Bucket.COMPROBANTES, List.of(ruta));
			assertThat(descartar(id)).hasStatus(404);
		}
	}

	@Test
	void id21DescartarNoFallaSiElArchivoNoSePuedeBorrar() {
		doThrow(new NoDisponible("caído", null)).when(almacen).borrar(any(), anyList());
		assertThat(descartar(leido("CON_ERROR", null))).hasStatus(204);
		nadaGuardado();
		assertThat(descartar(comprobante(resto, null, null, "POR_REVISAR", null, 0))).hasStatus(204);
	}

	@Test
	void id21OtrosEstadosNoSeDescartan() {
		UUID central = proveedor(resto, "Central", true);
		for (String estado : List.of("EN_PROCESO", "CONFIRMADO", "ANULADO")) {
			esError(descartar(comprobante(resto, central, "1", estado, "x/a.jpg", 0)), 409,
					ServicioComprobantes.NO_SE_DESCARTA);
		}
		assertThat(cuantos("comprobantes")).isEqualTo(3);
		verify(almacen, never()).borrar(any(), anyList());
	}

	@Test
	void cp121DescartarUnoAjenoEs404() {
		UUID ajeno = comprobante(negocio(), null, null, "CON_ERROR", "x/a.jpg", 0);
		assertThat(descartar(ajeno)).hasStatus(404);
		assertThat(jdbc.sql("select count(*) from public.comprobantes where id = :id")
			.param("id", ajeno)
			.query(Integer.class)
			.single()).isEqualTo(1);
		verify(almacen, never()).borrar(any(), anyList());
	}

	@Test
	void id1ElCocineroNoEntra() {
		UUID c = comprobante(resto, null, null, "EN_PROCESO", "x/a.jpg", 0);
		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n")
			.param("n", resto)
			.update();
		assertThat(ver("")).hasStatus(403);
		assertThat(ver("/" + c + "/archivo")).hasStatus(403);
		assertThat(descartar(c)).hasStatus(403);
		assertThat(cargar("FACTURA", null, jpg(100))).hasStatus(403);
		verify(almacen, never()).guardar(any(), anyString(), any(), any());
	}

}
