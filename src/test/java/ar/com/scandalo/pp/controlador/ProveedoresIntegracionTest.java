package ar.com.scandalo.pp.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Cuit;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores;
import ar.com.scandalo.pp.repositorio.RepositorioProveedores.DatosGuardados;
import ar.com.scandalo.pp.servicio.ServicioProveedores;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** Proveedores de punta a punta, con PostgreSQL (CU-13, PP-1, PP-2, CP-12). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class ProveedoresIntegracionTest {

	private static final String CUIT_A = "30-71234567-1";

	private static final String CUIT_B = "20-12345678-6";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	@Autowired
	private RepositorioProveedores repositorio;

	@Autowired
	private JdbcClient jdbc;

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

	private MvcTestResult pedir(HttpMethod metodo, String uri, String cuerpo) {
		var pedido = mvc.method(metodo)
			.uri("/proveedores" + uri)
			.with(jwt().jwt(j -> j.subject(ana.toString())))
			.header(NegocioActivo.CABECERA, resto.toString());
		return cuerpo == null ? pedido.exchange()
				: pedido.contentType(MediaType.APPLICATION_JSON).content(cuerpo).exchange();
	}

	private MvcTestResult ver(String uri) {
		return pedir(HttpMethod.GET, uri, null);
	}

	private void esperar(String uri, String json) {
		assertThat(ver(uri)).hasStatusOk().bodyJson().isLenientlyEqualTo(json);
	}

	private static String datos(String razon, String cuit) {
		return "{\"razonSocial\": \"%s\", \"cuit\": \"%s\"}".formatted(razon, cuit);
	}

	private UUID proveedor(String razon, String cuit) {
		assertThat(pedir(HttpMethod.POST, "", datos(razon, cuit))).hasStatus(201);
		return jdbc.sql("select id from public.proveedores where negocio_id = :n and cuit = :c")
			.param("n", resto)
			.param("c", new Cuit(cuit).valor())
			.query(UUID.class)
			.single();
	}

	private UUID insumo(String nombre) {
		return jdbc.sql("""
				insert into public.ingredientes (negocio_id, nombre, unidad_medida) values (:n, :nombre, 'KG')
				returning id""").param("n", resto).param("nombre", nombre).query(UUID.class).single();
	}

	private void comprobante(UUID proveedor, String tipo, String numero, int haceDias, String total, String estado) {
		jdbc.sql("""
				insert into public.comprobantes
				    (negocio_id, proveedor_id, tipo, numero_comprobante, fecha_emision, monto_total, estado, origen)
				values (:n, :p, :t, :num, (now() at time zone 'America/Argentina/Buenos_Aires')::date - :d,
				        cast(:total as numeric), :e, 'MANUAL')""")
			.param("n", resto)
			.param("p", proveedor)
			.param("t", tipo)
			.param("num", numero)
			.param("d", haceDias)
			.param("total", total)
			.param("e", estado)
			.update();
	}

	private static void esError(MvcTestResult r, int estado, String mensaje) {
		assertThat(r).hasStatus(estado).bodyJson().extractingPath("$.mensaje").isEqualTo(mensaje);
	}

	@Test
	void pp1AltaCompletaYEdicion() {
		assertThat(pedir(HttpMethod.POST, "", """
				{"razonSocial": " Lácteos  del Sur S.R.L. ", "cuit": "30712345671", "telefono": "011 15 5555-1234",
				 "email": "lacteos@correo.com", "rubro": "Lácteos", "observaciones": "Reparte martes"}"""))
			.hasStatus(201);
		UUID id = jdbc.sql("select id from public.proveedores where negocio_id = :n")
			.param("n", resto)
			.query(UUID.class)
			.single();
		esperar("/" + id, """
				{"razonSocial": "Lácteos del Sur S.R.L.", "cuit": "30-71234567-1", "telefono": "+54 11 5555-1234",
				 "email": "lacteos@correo.com", "rubro": "Lácteos", "observaciones": "Reparte martes",
				 "activo": true, "insumos": [], "comprobantes": [], "eliminable": true}""");

		assertThat(pedir(HttpMethod.PUT, "/" + id, datos("Lácteos", CUIT_A))).hasStatus(204);
		esperar("/" + id, """
				{"razonSocial": "Lácteos", "telefono": null, "email": null, "rubro": null, "observaciones": null}""");
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "' '|" + CUIT_A + "|||" + ServicioProveedores.FALTA_RAZON_SOCIAL,
			"Sur||||" + Cuit.INVALIDO, "Sur|30-71234567-9|||" + Cuit.INVALIDO,
			"Sur|" + CUIT_A + "|5555-1234||" + ServicioProveedores.TELEFONO_INVALIDO,
			"Sur|" + CUIT_A + "||sin arroba|" + ServicioProveedores.CORREO_INVALIDO })
	void pp1Validaciones(String razon, String cuit, String telefono, String email, String mensaje) {
		esError(pedir(HttpMethod.POST, "",
				"{\"razonSocial\": \"%s\", \"cuit\": \"%s\", \"telefono\": \"%s\", \"email\": \"%s\"}".formatted(razon,
						cuit == null ? "" : cuit, telefono == null ? "" : telefono, email == null ? "" : email)),
				400, mensaje);
	}

	@Test
	void pp1LimitesDeLargo() {
		assertThat(pedir(HttpMethod.POST, "", datos("x".repeat(151), CUIT_A))).hasStatus(400);
		assertThat(pedir(HttpMethod.POST, "", datos("x".repeat(150), CUIT_A))).hasStatus(201);
	}

	@Test
	void pp1CuitRepetidoTambienEntreInactivos() {
		UUID sur = proveedor("Lácteos del Sur S.R.L.", CUIT_A);
		assertThat(pedir(HttpMethod.PUT, "/" + sur + "/estado", "{\"activo\": false}")).hasStatus(204);
		String repetido = "Ya tenés un proveedor con ese CUIT: Lácteos del Sur S.R.L.";
		esError(pedir(HttpMethod.POST, "", datos("Otro", "30712345671")), 409, repetido);

		UUID otro = proveedor("Otro", CUIT_B);
		esError(pedir(HttpMethod.PUT, "/" + otro, datos("Otro", CUIT_A)), 409, repetido);
		// El propio CUIT no cuenta como repetido, y otro negocio puede usarlo.
		assertThat(pedir(HttpMethod.PUT, "/" + otro, datos("Otro más", CUIT_B))).hasStatus(204);
		resto = negocio();
		proveedor("Lácteos", CUIT_A);
	}

	@Test
	void pp1ElIndiceFrenaDosAltasSimultaneas() {
		proveedor("Sur", CUIT_A);
		var datos = new DatosGuardados("Sur 2", CUIT_A, null, null, null, null);
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> repositorio.insertar(resto, datos))
			.isInstanceOf(DuplicateKeyException.class);
	}

	@Test
	void pp1ListaBuscaYFiltra() {
		UUID sur = proveedor("Lácteos del Sur", CUIT_A);
		UUID carnes = proveedor("Carnes Don Julio", CUIT_B);
		comprobante(sur, "FACTURA", "1", 3, "100", "CONFIRMADO");
		comprobante(sur, "FACTURA", "2", 1, "100", "ANULADO");
		pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + insumo("Manteca") + "\"]");
		pedir(HttpMethod.PUT, "/" + carnes + "/estado", "{\"activo\": false}");

		esperar("", """
				{"encontrados": 2, "total": 2, "activos": 1, "proveedores": [
				  {"razonSocial": "Carnes Don Julio", "activo": false, "insumos": 0, "ultimaCompra": null},
				  {"razonSocial": "Lácteos del Sur", "activo": true, "insumos": 1}]}""");
		String soloSur = "{\"encontrados\": 1, \"total\": 2, \"proveedores\": [{\"razonSocial\": \"Lácteos del Sur\"}]}";
		esperar("?estado=ACTIVOS", soloSur);
		esperar("?buscar=LACTEOS", soloSur);
		esperar("?buscar=30712345", soloSur);
		esperar("?buscar=30-712", soloSur);
		esperar("?estado=INACTIVOS&buscar=sur", "{\"encontrados\": 0, \"total\": 2, \"proveedores\": []}");
		esperar("?pagina=2", "{\"encontrados\": 2, \"proveedores\": []}");
		assertThat(ver("?estado=X")).hasStatus(400);
		assertThat(ver("?pagina=0")).hasStatus(400);
		assertThat(ver("")).bodyJson()
			.extractingPath("$.proveedores[1].ultimaCompra")
			.isEqualTo(jdbc
				.sql("select max(fecha_emision)::text from public.comprobantes where proveedor_id = :p and estado = 'CONFIRMADO'")
				.param("p", sur)
				.query(String.class)
				.single());
	}

	@Test
	void pp1EliminaSoloSinComprobantesNiPedidos() {
		UUID sur = proveedor("Sur", CUIT_A);
		UUID manteca = insumo("Manteca");
		pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + manteca + "\"]");
		assertThat(pedir(HttpMethod.DELETE, "/" + sur, null)).hasStatus(204);
		assertThat(ver("/" + sur)).hasStatus(404);
		assertThat(jdbc.sql("select count(*) from public.ingredientes where id = :i")
			.param("i", manteca)
			.query(Integer.class)
			.single()).isOne();

		UUID conFactura = proveedor("Con factura", CUIT_A);
		comprobante(conFactura, "FACTURA", "1", 1, "10", "ANULADO");
		UUID conPedido = proveedor("Con pedido", CUIT_B);
		jdbc.sql("insert into public.pedidos_proveedor (negocio_id, proveedor_id, creado_por) values (:n, :p, :u)")
			.param("n", resto)
			.param("p", conPedido)
			.param("u", ana)
			.update();
		for (UUID id : new UUID[] { conFactura, conPedido }) {
			esError(pedir(HttpMethod.DELETE, "/" + id, null), 409, ServicioProveedores.EN_USO);
			esperar("/" + id, "{\"eliminable\": false}");
		}
	}

	@Test
	void pp2EditaLosInsumos() {
		UUID sur = proveedor("Sur", CUIT_A);
		UUID norte = proveedor("Norte", CUIT_B);
		UUID crema = insumo("Crema");
		UUID manteca = insumo("Manteca");
		assertThat(pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + crema + "\", \"" + crema + "\"]"))
			.hasStatus(204);
		assertThat(pedir(HttpMethod.PUT, "/" + norte + "/ingredientes", "[\"" + crema + "\"]")).hasStatus(204);
		assertThat(pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + manteca + "\"]")).hasStatus(204);
		assertThat(ver("/" + sur)).bodyJson().extractingPath("$.insumos[*].nombre").asArray()
			.containsExactly("Manteca");
		assertThat(ver("/" + norte)).bodyJson().extractingPath("$.insumos[*].nombre").asArray()
			.containsExactly("Crema");
		// Lo destildado vuelve al tildarlo de nuevo.
		pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + manteca + "\", \"" + crema + "\"]");
		assertThat(ver("/" + sur)).bodyJson().extractingPath("$.insumos[*].nombre").asArray()
			.containsExactly("Crema", "Manteca");
		assertThat(pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[null]")).hasStatus(400);
		assertThat(pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[]")).hasStatus(204);
		esperar("/" + sur, "{\"insumos\": []}");
	}

	@Test
	void pp2InsumoDeOtroNegocioNoCambiaNada() {
		UUID ajeno = insumo("Ajeno");
		resto = negocio();
		UUID sur = proveedor("Sur", CUIT_A);
		UUID propio = insumo("Propio");
		pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + propio + "\"]");
		assertThat(pedir(HttpMethod.PUT, "/" + sur + "/ingredientes", "[\"" + ajeno + "\"]")).hasStatus(404);
		esperar("/" + sur, "{\"insumos\": [{\"nombre\": \"Propio\"}]}");
	}

	@Test
	void pp1ComprasDelUltimoMes() {
		UUID sur = proveedor("Sur", CUIT_A);
		UUID norte = proveedor("Norte", CUIT_B);
		comprobante(sur, "FACTURA", "1", 5, "100000", "CONFIRMADO");
		comprobante(sur, "FACTURA", "2", 30, "64200", "CONFIRMADO");
		comprobante(sur, "FACTURA", "3", 31, "1", "CONFIRMADO");
		comprobante(sur, "FACTURA", "4", 2, "2", "ANULADO");
		comprobante(sur, "REMITO", "5", 1, "0", "CONFIRMADO");
		comprobante(norte, "FACTURA", "1", 1, "200000", "CONFIRMADO");
		esperar("/compras", """
				[{"razonSocial": "Norte", "total": 200000.00}, {"razonSocial": "Sur", "total": 164200.00}]""");
		assertThat(ver("/" + sur)).bodyJson().extractingPath("$.comprobantes[*].numero").asArray()
			.containsExactly("5", "1", "2");
	}

	@Test
	void id1ActivosParaElegirAlCargarUnComprobante() {
		UUID viejo = proveedor("Viejo", CUIT_A);
		pedir(HttpMethod.PUT, "/" + viejo + "/estado", "{\"activo\": false}");
		UUID sur = proveedor("Sur", CUIT_B);
		assertThat(ver("/activos")).hasStatusOk().bodyJson()
			.isStrictlyEqualTo("[{\"id\": \"%s\", \"razonSocial\": \"Sur\", \"cuit\": \"%s\"}]".formatted(sur, CUIT_B));
	}

	@Test
	void pp1ElCocineroNoEntra() {
		UUID sur = proveedor("Sur", CUIT_A);
		jdbc.sql("update public.usuario_negocios set rol = 'COCINERO' where negocio_id = :n")
			.param("n", resto)
			.update();
		assertThat(ver("")).hasStatus(403);
		assertThat(ver("/compras")).hasStatus(403);
		assertThat(ver("/activos")).hasStatus(403);
		probarTodas(sur, 403);
		assertThat(pedir(HttpMethod.POST, "", datos("Otro", CUIT_B))).hasStatus(403);
	}

	@Test
	void cp12ProveedorDeOtroNegocioEs404() {
		UUID sur = proveedor("Sur", CUIT_A);
		resto = negocio();
		probarTodas(sur, 404);
		esperar("", "{\"total\": 0, \"proveedores\": []}");
		assertThat(jdbc.sql("select activo from public.proveedores where id = :p")
			.param("p", sur)
			.query(Boolean.class)
			.single()).isTrue();
	}

	private void probarTodas(UUID id, int estado) {
		assertThat(ver("/" + id)).hasStatus(estado);
		assertThat(pedir(HttpMethod.PUT, "/" + id, datos("Nuevo", CUIT_B))).hasStatus(estado);
		assertThat(pedir(HttpMethod.PUT, "/" + id + "/estado", "{\"activo\": false}")).hasStatus(estado);
		assertThat(pedir(HttpMethod.PUT, "/" + id + "/ingredientes", "[]")).hasStatus(estado);
		assertThat(pedir(HttpMethod.DELETE, "/" + id, null)).hasStatus(estado);
	}

}
