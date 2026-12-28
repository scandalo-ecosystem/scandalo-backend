package ar.com.scandalo.comun.seguridad;

import static ar.com.scandalo.ConsultasContadas.CONSULTAS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import ar.com.scandalo.ConsultasContadas;
import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.comun.negocio.NegocioActivo;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/**
 * Los controles de cada solicitud, con todos prendidos: una sola consulta y las respuestas de siempre
 * (RNF-01, RNF-05, SG-1, SG-7, CP-12.2).
 */
@SpringBootTest(properties = "scandalo.acceso-desarrolladores=true")
@AutoConfigureMockMvc
@Import({ TestcontainersConfiguration.class, ConsultasContadas.class })
class ControlesIntegracionTest {

	private static final String RUTA = "/alertas/sin-leer";

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	private final UUID ana = UUID.randomUUID();

	private final String correo = ana + "@ejemplo.com";

	private final UUID sesion = UUID.randomUUID();

	private final Map<String, Object> metadatos = new HashMap<>(Map.of(Consentimientos.CLAVE, "2026-12-28T00:00:00Z"));

	private UUID negocio;

	@BeforeEach
	void preparar() {
		usuarios.insertar(ana, correo, "Ana", Instant.now());
		negocio = negocios.crearConDueno(ana, new NuevoNegocio("Bar", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
		jdbc.sql("insert into public.desarrolladores_aut (email) values (:e)").param("e", correo).update();
	}

	private MvcTestResult pedir(UUID negocioId) {
		return mvc.get()
			.uri(RUTA)
			.header(NegocioActivo.CABECERA, negocioId.toString())
			.with(jwt().jwt(j -> j.subject(ana.toString())
				.claim("email", correo.toUpperCase())
				.claim("session_id", sesion.toString())
				.claim("user_metadata", metadatos)))
			.exchange();
	}

	private void eliminarCuenta() {
		jdbc.sql("update public.usuarios set email = :e where id = :id")
			.param("e", CuentasEliminadas.correoAnonimo(ana))
			.param("id", ana)
			.update();
	}

	private void quitarDeLaLista() {
		jdbc.sql("update public.desarrolladores_aut set activo = false where email = :e").param("e", correo).update();
	}

	@Test
	void rnf01LosControlesHacenUnaSolaConsulta() {
		assertThat(pedir(negocio)).as("la primera anota el ingreso").hasStatusOk();

		CONSULTAS.set(0);
		assertThat(pedir(negocio)).hasStatusOk();
		assertThat(CONSULTAS).as("una de los controles y una de los datos").hasValue(2);
	}

	@Test
	void rnf01SinElConsentimientoEnElTokenTampocoSumaConsultas() {
		pedir(negocio);
		metadatos.clear();

		CONSULTAS.set(0);
		assertThat(pedir(negocio)).hasStatusOk();
		assertThat(CONSULTAS).hasValue(2);
	}

	@Test
	void quitarElAccesoValeEnLaSolicitudSiguiente() {
		assertThat(pedir(negocio)).hasStatusOk();
		jdbc.sql("delete from public.usuario_negocios where usuario_id = :u").param("u", ana).update();

		assertThat(pedir(negocio)).hasStatus(403).bodyJson().isLenientlyEqualTo("""
				{"mensaje": "No tenés acceso a este negocio.", "detalles": ["sin_acceso"]}""");
	}

	@Test
	void cp122NegocioAjenoEs403() {
		UUID beto = UUID.randomUUID();
		usuarios.insertar(beto, beto + "@ejemplo.com", "Beto", Instant.now());
		UUID ajeno = negocios.crearConDueno(beto,
				new NuevoNegocio("Otro", Rubro.BAR, null, Moneda.ARS, Plan.BASICO));

		assertThat(pedir(ajeno)).hasStatus(403);
		assertThat(pedir(UUID.randomUUID())).hasStatus(403);
	}

	@Test
	void cadaRechazoTieneSuRespuesta() {
		assertThat(pedir(negocio)).hasStatusOk();
		quitarDeLaLista();
		assertThat(pedir(negocio)).hasStatus(403)
			.bodyJson()
			.extractingPath("$.detalles[0]")
			.isEqualTo("desarrollador_no_autorizado");
		eliminarCuenta();
		assertThat(pedir(negocio)).hasStatus(401);
	}

	@Test
	void siFallanVariosRespondeElPrimero() {
		eliminarCuenta();
		quitarDeLaLista();
		metadatos.clear();
		assertThat(pedir(UUID.randomUUID())).as("cuenta eliminada").hasStatus(401);

		jdbc.sql("delete from public.usuario_negocios where usuario_id = :u").param("u", ana).update();
		jdbc.sql("delete from public.usuarios where id = :u").param("u", ana).update();
		assertThat(pedir(negocio)).as("sin aceptar los documentos").hasStatus(403)
			.bodyJson()
			.extractingPath("$.detalles[0]")
			.isEqualTo(Consentimientos.FALTA);

		metadatos.put(Consentimientos.CLAVE, "2026-12-28T00:00:00Z");
		assertThat(pedir(negocio)).as("fuera de la lista").hasStatus(403)
			.bodyJson()
			.extractingPath("$.detalles[0]")
			.isEqualTo("desarrollador_no_autorizado");
	}

}
