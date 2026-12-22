package ar.com.scandalo.comun.controlador;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

/** Recurso de estado que consulta Render antes de dirigir tráfico (Arquitectura 4.2). */
@WebMvcTest(EstadoController.class)
@org.springframework.context.annotation.Import(ar.com.scandalo.comun.seguridad.SeguridadConfig.class)
@TestPropertySource(properties = "scandalo.version=9.9.9")
class EstadoControllerTest {

	@Autowired
	private MockMvcTester mvc;

	@Test
	void devuelveServicioVersionYEstado() {
		assertThat(mvc.get().uri("/estado")).hasStatusOk()
			.bodyJson()
			.isLenientlyEqualTo("""
					{"servicio": "scandalo-backend", "version": "9.9.9", "estado": "ok"}
					""");
	}

	@Test
	void permiteLaConsultaDesdeLaWeb() {
		assertThat(mvc.get().uri("/estado").header("Origin", "http://localhost:4200"))
			.hasStatusOk()
			.hasHeader("Access-Control-Allow-Origin", "http://localhost:4200");
	}

}
