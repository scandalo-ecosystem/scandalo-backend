package ar.com.scandalo.sg.controlador;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import ar.com.scandalo.comun.error.ErrorDeNegocio;
import ar.com.scandalo.comun.seguridad.SeguridadConfig;
import ar.com.scandalo.sg.servicio.ServicioRecuperacion;

/** API de recuperación de la contraseña, pública (CU-03, SG-4). */
@WebMvcTest(RecuperacionController.class)
@Import(SeguridadConfig.class)
class RecuperacionControllerTest {

	@Autowired
	private MockMvcTester mvc;

	@MockitoBean
	private ServicioRecuperacion recuperacion;

	private MockMvcTester.MockMvcRequestBuilder post(String uri, String cuerpo) {
		return mvc.post().uri(uri).contentType(MediaType.APPLICATION_JSON).content(cuerpo);
	}

	@Test
	void sg4PedirElEnlaceEsPublicoYResponde204() {
		assertThat(post("/auth/recuperar", """
				{"email": "ana@ejemplo.com"}""")).hasStatus(204);
		verify(recuperacion).recuperar("ana@ejemplo.com");
	}

	@Test
	void sg4CorreoInvalidoEs400() {
		assertThat(post("/auth/recuperar", """
				{"email": "no-es-correo"}""")).hasStatus(400);
		verify(recuperacion, never()).recuperar(anyString());
	}

	@Test
	void sg4NuevaContrasenaResponde204() {
		assertThat(post("/auth/nueva-contrasena", """
				{"tokenAcceso": "token", "contrasena": "Cocina2027"}""")).hasStatus(204);
		verify(recuperacion).definirContrasena("token", "Cocina2027");
	}

	@Test
	void sg4EnlaceVencidoEs401ConElMensaje() {
		doThrow(new ErrorDeNegocio(401, ServicioRecuperacion.ENLACE_VENCIDO)).when(recuperacion)
			.definirContrasena("viejo", "Cocina2027");

		assertThat(post("/auth/nueva-contrasena", """
				{"tokenAcceso": "viejo", "contrasena": "Cocina2027"}""")).hasStatus(401)
			.bodyJson()
			.extractingPath("$.mensaje")
			.isEqualTo(ServicioRecuperacion.ENLACE_VENCIDO);
	}

}
