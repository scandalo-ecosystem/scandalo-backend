package ar.com.scandalo.comun.negocio;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import ar.com.scandalo.TestcontainersConfiguration;
import ar.com.scandalo.comun.dominio.Plan;
import ar.com.scandalo.sg.dominio.Moneda;
import ar.com.scandalo.sg.dominio.Rubro;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios;
import ar.com.scandalo.sg.repositorio.RepositorioNegocios.NuevoNegocio;
import ar.com.scandalo.sg.repositorio.RepositorioUsuarios;

/** CP-12. Aislamiento entre negocios, de punta a punta con PostgreSQL (RNF-05). */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class AislamientoEntreNegociosTest {

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private RepositorioUsuarios usuarios;

	@Autowired
	private RepositorioNegocios negocios;

	private UUID usuario() {
		UUID id = UUID.randomUUID();
		usuarios.insertar(id, id + "@ejemplo.com", "Prueba", Instant.now());
		return id;
	}

	private UUID negocio(UUID dueno, String nombre) {
		return negocios.crearConDueno(dueno, new NuevoNegocio(nombre, Rubro.BAR, null, Moneda.ARS, Plan.BASICO));
	}

	private static RequestPostProcessor como(UUID usuario) {
		return jwt().jwt(j -> j.subject(usuario.toString()));
	}

	@Test
	void cp121RecursoDeOtroNegocioEs404() {
		UUID a = usuario();
		UUID b = usuario();
		negocio(a, "Negocio A");
		UUID negocioB = negocio(b, "Negocio B");

		assertThat(mvc.get().uri("/negocios/" + negocioB).with(como(a))).hasStatus(404);
		assertThat(mvc.get().uri("/negocios/" + UUID.randomUUID()).with(como(a))).hasStatus(404);
		assertThat(mvc.get().uri("/negocios/" + negocioB).with(como(b))).hasStatusOk();
	}

	@Test
	void cp122NegocioActivoAjenoEs403() {
		UUID a = usuario();
		UUID b = usuario();
		UUID negocioA = negocio(a, "Negocio A");
		UUID negocioB = negocio(b, "Negocio B");

		assertThat(mvc.get().uri("/negocio").with(como(a)).header(NegocioActivo.CABECERA, negocioB.toString()))
			.hasStatus(403);
		assertThat(mvc.get().uri("/negocio").with(como(a)).header(NegocioActivo.CABECERA, negocioA.toString()))
			.hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"nombre": "Negocio A", "rol": "DUENO"}""");
	}

	@Test
	void listaSoloLosPropios() {
		UUID a = usuario();
		UUID b = usuario();
		negocio(a, "Negocio A");
		negocio(b, "Negocio B");

		assertThat(mvc.get().uri("/me/negocios").with(como(a))).hasStatusOk().bodyJson().isLenientlyEqualTo("""
				[{"nombre": "Negocio A"}]""");
	}

}
